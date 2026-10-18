package io.dagrion;

import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestClient;

@Configuration
public class OAuthConfiguration {
  @Bean @Order(1)
  SecurityFilterChain oauthChain(HttpSecurity http, AccountService accounts, Environment env) throws Exception {
    var registrations=new ArrayList<ClientRegistration>();
    String base=env.getProperty("PUBLIC_APP_URL","http://localhost:3000");
    for(String provider:List.of("google","github")) {
      if(!accounts.configured(provider.toUpperCase(Locale.ROOT))) continue;
      var builder=(provider.equals("google") ? CommonOAuth2Provider.GOOGLE : CommonOAuth2Provider.GITHUB).getBuilder(provider)
          .clientId(env.getRequiredProperty(provider.toUpperCase(Locale.ROOT)+"_CLIENT_ID"))
          .clientSecret(env.getRequiredProperty(provider.toUpperCase(Locale.ROOT)+"_CLIENT_SECRET"))
          .redirectUri(base+"/api/auth/oauth2/callback/"+provider);
      if(provider.equals("github")) builder.scope("read:user","user:email");
      registrations.add(builder.build());
    }
    http.securityMatcher("/api/auth/oauth2/**");
    if(registrations.isEmpty()) {
      http.authorizeHttpRequests(a->a.anyRequest().denyAll());
      return http.build();
    }
    http.authorizeHttpRequests(a->a.anyRequest().permitAll());
    var repository=new InMemoryClientRegistrationRepository(registrations);
    var resolver=new org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver(repository,"/api/auth/oauth2/authorization");
    resolver.setAuthorizationRequestCustomizer(org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers.withPkce());
    http.oauth2Login(o->o.clientRegistrationRepository(repository)
        .loginPage(base+"/")
        .authorizationEndpoint(a->a.authorizationRequestResolver(resolver))
        .redirectionEndpoint(r->r.baseUri("/api/auth/oauth2/callback/*"))
        .userInfoEndpoint(info->info.userService(request->{
          var user=new DefaultOAuth2UserService().loadUser(request);
          var attrs=new HashMap<String,Object>(user.getAttributes());
          // GitHub's public profile email is not proof of verified ownership.
          var emails=RestClient.create().get().uri("https://api.github.com/user/emails")
              .header("Authorization","Bearer "+request.getAccessToken().getTokenValue())
              .retrieve().body(List.class);
          if(emails!=null) for(Object item:emails) {
            var email=(Map<?,?>)item;
            if(Boolean.TRUE.equals(email.get("verified")) && Boolean.TRUE.equals(email.get("primary"))) {
              attrs.put("email",email.get("email")); attrs.put("email_verified",true); break;
            }
          }
          return new DefaultOAuth2User(user.getAuthorities(),attrs,"id");
        }))
        .successHandler((req,res,authentication)->{
          try {
            var auth=(OAuth2AuthenticationToken)authentication;
            var principal=auth.getPrincipal();
            String handoff=accounts.oauth(auth.getAuthorizedClientRegistrationId(),principal.getName(),
                principal.getAttribute("email"),Boolean.TRUE.equals(principal.getAttribute("email_verified")));
            if(req.getSession(false)!=null) req.getSession(false).invalidate();
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            res.sendRedirect(base+"/#oauth="+handoff);
          } catch(Exception failure) {
            if(req.getSession(false)!=null) req.getSession(false).invalidate();
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            res.sendRedirect(base+"/#auth-error=provider-account");
          }
        })
        .failureHandler((req,res,failure)->{
          if(req.getSession(false)!=null) req.getSession(false).invalidate();
          res.sendRedirect(base+"/#auth-error=provider-login");
        }));
    return http.build();
  }
}
