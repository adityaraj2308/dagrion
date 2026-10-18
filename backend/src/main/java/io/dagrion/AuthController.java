package io.dagrion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.bind.annotation.*;

@io.swagger.v3.oas.annotations.security.SecurityRequirements
@RestController
@RequestMapping("/api/auth")
public class AuthController {
  final AccountService accounts;
  final Access access;
  final JdbcTemplate db;
  final JwtDecoder decoder;
  public AuthController(AccountService accounts, Access access, JdbcTemplate db, JwtDecoder decoder) {
    this.accounts=accounts; this.access=access; this.db=db; this.decoder=decoder;
  }
  public record Email(@NotBlank @jakarta.validation.constraints.Email @Size(max=254) String email) { public Email { email = AccountEmail.normalize(email); } }
  public record Token(@NotBlank @Size(max=128) String token) {}
  public record Reset(@NotBlank @Size(max=128) String token, @NotNull @Size(min=10,max=72) String password) {}
  public record Change(@NotNull @Size(max=72) String currentPassword, @NotNull @Size(min=10,max=72) String password) {}
  @GetMapping("/configuration") public Object configuration() {return accounts.configuration();}
  @PostMapping("/register") public Object register(@Valid @RequestBody Model.Registration c) {return accounts.register(c);}
  @PostMapping("/login") public Object login(@Valid @RequestBody Model.Credentials c) {return accounts.login(c);}
  @PostMapping("/forgot-password") public Object forgot(@Valid @RequestBody Email e) {accounts.requestEmail(e.email(),"RESET"); return Map.of("message","If the account exists and delivery succeeds, you will receive a reset link. If no email arrives, try again later.");}
  @PostMapping("/resend-verification") public Object resend(@Valid @RequestBody Email e) {accounts.requestEmail(e.email(),"VERIFY"); return Map.of("message","If verification is needed and delivery succeeds, you will receive a link. If no email arrives, try again later.");}
  @PostMapping("/reset-password") public void reset(@Valid @RequestBody Reset r) {accounts.reset(r.token(),r.password());}
  @PostMapping("/verify-email") public void verify(@Valid @RequestBody Token r) {accounts.verify(r.token());}
  @PostMapping("/oauth-exchange") public Object exchange(@Valid @RequestBody Token r) {return accounts.exchange(r.token());}
  @GetMapping("/me") public Object me() {return db.queryForMap("select id,email,full_name,email_verified,created_at from app_user where id=?",access.user());}
  public record Profile(@NotBlank @Size(max=120) String fullName) {}
  @PatchMapping("/me") public void profile(@Valid @RequestBody Profile r) {accounts.updateProfile(access.user(),r.fullName());}
  @PostMapping("/change-password") public void change(@RequestHeader("Authorization") String header,@Valid @RequestBody Change r) {accounts.changePassword(access.user(),UUID.fromString(decoder.decode(header.substring(7)).getId()),r.currentPassword(),r.password());}
  @PostMapping("/logout-others") public void others(@RequestHeader("Authorization") String header) {accounts.revokeOthers(access.user(),UUID.fromString(decoder.decode(header.substring(7)).getId()));}
  @PostMapping("/logout-all") public void all() {accounts.revokeAll(access.user());}
  @PostMapping("/logout") public void logout(@RequestHeader("Authorization") String header) {
    UUID user=access.user();
    db.update("delete from auth_session where user_id=? and id=?",user,UUID.fromString(decoder.decode(header.substring(7)).getId()));
  }
}
