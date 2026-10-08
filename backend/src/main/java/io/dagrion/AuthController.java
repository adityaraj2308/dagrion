package io.dagrion;

import jakarta.validation.Valid;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@io.swagger.v3.oas.annotations.security.SecurityRequirements
@RestController
@RequestMapping("/api/auth")
public class AuthController {
  final JdbcTemplate db;
  final PasswordEncoder passwords;
  final JwtEncoder encoder;

  public AuthController(JdbcTemplate db, PasswordEncoder p, JwtEncoder e) {
    this.db = db;
    passwords = p;
    encoder = e;
  }

  @PostMapping("/register")
  public Map<String, String> register(@Valid @RequestBody Model.Credentials c) {
    UUID id = UUID.randomUUID();
    db.update(
        "insert into app_user(id,email,password_hash) values(?,?,?)",
        id,
        c.email().toLowerCase(Locale.ROOT),
        passwords.encode(c.password()));
    return token(id);
  }

  @PostMapping("/login")
  public Map<String, String> login(@Valid @RequestBody Model.Credentials c) {
    var rows =
        db.queryForList(
            "select id,password_hash from app_user where email=?",
            c.email().toLowerCase(Locale.ROOT));
    if (rows.isEmpty()
        || !passwords.matches(c.password(), (String) rows.getFirst().get("password_hash")))
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    return token((UUID) rows.getFirst().get("id"));
  }

  private Map<String, String> token(UUID id) {
    var now = Instant.now();
    var claims =
        JwtClaimsSet.builder()
            .issuer("dagrion")
            .subject(id.toString())
            .issuedAt(now)
            .expiresAt(now.plusSeconds(3600))
            .build();
    return Map.of(
        "token",
        encoder
            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue());
  }
}
