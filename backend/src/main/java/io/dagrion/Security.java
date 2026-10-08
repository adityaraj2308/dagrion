package io.dagrion;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class Security {
  public record Identity(UUID userId, UUID projectId, boolean worker) {}

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  JwtEncoder jwtEncoder(@Value("${dagrion.jwt-secret}") String secret) {
    if (secret.length() < 32)
      throw new IllegalArgumentException("JWT_SECRET must contain at least 32 characters");
    return new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
  }

  @Bean
  JwtDecoder jwtDecoder(@Value("${dagrion.jwt-secret}") String secret) {
    var decoder =
        NimbusJwtDecoder.withSecretKey(
                new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
            .macAlgorithm(MacAlgorithm.HS256)
            .build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer("dagrion"));
    return decoder;
  }

  @Bean
  SecurityFilterChain chain(
      HttpSecurity http,
      JwtDecoder decoder,
      JdbcTemplate db,
      @Value("${dagrion.worker-secret}") String workerSecret,
      @Value("${METRICS_TOKEN:}") String metricsToken,
      @Value("${API_RATE_PER_MINUTE:1200}") int apiRate)
      throws Exception {
    if (workerSecret.length() < 32)
      throw new IllegalArgumentException("WORKER_SECRET must contain at least 32 characters");
    return http.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            a ->
                a.requestMatchers(
                        "/api/auth/**",
                        "/actuator/health",
                        "/v3/api-docs/**",
                        "/swagger-ui/**",
                        "/swagger-ui.html")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .exceptionHandling(
            e ->
                e.authenticationEntryPoint((r, s, x) -> s.sendError(401))
                    .accessDeniedHandler((r, s, x) -> s.sendError(403)))
        .addFilterBefore(
            new AuthFilter(decoder, db, workerSecret, metricsToken, apiRate),
            UsernamePasswordAuthenticationFilter.class)
        .build();
  }

  static class AuthFilter extends OncePerRequestFilter {
    final JwtDecoder decoder;
    final JdbcTemplate db;
    final String secret;
    final String metricsToken;
    final int apiRate;
    final ConcurrentHashMap<String, long[]> limits = new ConcurrentHashMap<>();

    AuthFilter(JwtDecoder d, JdbcTemplate db, String s, String metricsToken, int apiRate) {
      decoder = d;
      this.db = db;
      secret = s;
      this.metricsToken = metricsToken;
      this.apiRate = apiRate;
    }

    protected void doFilterInternal(
        HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws java.io.IOException, ServletException {
      long window = System.currentTimeMillis() / 60000;
      if (limits.size() > 10000) limits.entrySet().removeIf(e -> e.getValue()[0] < window);
      boolean authRoute = req.getRequestURI().startsWith("/api/auth/");
      String address = req.getRemoteAddr() + (authRoute ? ":auth" : ":api");
      long[] bucket =
          limits.compute(
              address,
              (k, v) ->
                  v == null || v[0] != window
                      ? new long[] {window, 1}
                      : new long[] {window, v[1] + 1});
      if (bucket[1] > (authRoute ? 20 : apiRate)) {
        res.setHeader("Retry-After", "60");
        res.sendError(429);
        return;
      }
      if (req.getRequestURI().equals("/actuator/prometheus")) {
        String provided = req.getHeader("Authorization");
        if (metricsToken.isBlank()
            || provided == null
            || !MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + metricsToken).getBytes(StandardCharsets.UTF_8))) {
          res.sendError(401);
          return;
        }
        SecurityContextHolder.getContext()
            .setAuthentication(
                new UsernamePasswordAuthenticationToken(
                    new Identity(null, null, false), null, List.of()));
        chain.doFilter(req, res);
        return;
      }
      Identity identity = null;
      try {
        String worker = req.getHeader("X-Worker-Secret"),
            key = req.getHeader("X-API-Key"),
            auth = req.getHeader("Authorization");
        if (worker != null
            && MessageDigest.isEqual(
                worker.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8)))
          identity = new Identity(null, null, true);
        else if (key != null) {
          var projects =
              db.queryForList(
                  "select project_id from api_key where key_hash=? and revoked_at is null",
                  UUID.class,
                  Json.hash(key));
          if (!projects.isEmpty()) identity = new Identity(null, projects.getFirst(), false);
        } else if (auth != null && auth.startsWith("Bearer "))
          identity =
              new Identity(
                  UUID.fromString(decoder.decode(auth.substring(7)).getSubject()), null, false);
      } catch (JwtException | IllegalArgumentException e) {
        res.sendError(401);
        return;
      }
      if (identity != null)
        SecurityContextHolder.getContext()
            .setAuthentication(new UsernamePasswordAuthenticationToken(identity, null, List.of()));
      chain.doFilter(req, res);
    }
  }
}
