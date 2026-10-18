package io.dagrion;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
  final JdbcTemplate db;
  final PasswordEncoder passwords;
  final JwtEncoder encoder;
  final AccountMail mail;
  final Environment env;
  private final String dummyHash;
  public AccountService(JdbcTemplate db, PasswordEncoder passwords, JwtEncoder encoder,
      AccountMail mail, Environment env) {
    this.db=db; this.passwords=passwords; this.encoder=encoder; this.mail=mail; this.env=env;
    dummyHash=passwords.encode(UUID.randomUUID().toString());
  }
  static String randomToken() {
    byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
  static void validatePassword(String password) {
    if(password==null || password.codePointCount(0,password.length())<10 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
      throw new IllegalArgumentException("Password must contain at least 10 characters and at most 72 UTF-8 bytes");
  }
  static String validateFullName(String value) {
    if(value==null) throw new IllegalArgumentException("Full name is required");
    String name=value.replaceAll("(?U)^\\s+|\\s+$", "");
    if(name.isEmpty() || name.length()>120) throw new IllegalArgumentException("Full name must contain 1–120 characters");
    return name;
  }
  @Transactional
  public void updateProfile(UUID id,String fullName) {
    db.update("update app_user set full_name=? where id=?",validateFullName(fullName),id);
  }
  boolean verificationRequired() {return true;}
  public Map<String,Object> configuration() {
    return Map.of("email", mail.configured(), "verificationRequired", verificationRequired(),
        "google", configured("GOOGLE"), "github", configured("GITHUB"));
  }
  boolean configured(String provider) {
    return !env.getProperty(provider+"_CLIENT_ID", "").isBlank()
        && !env.getProperty(provider+"_CLIENT_SECRET", "").isBlank();
  }
  @Transactional
  public Map<String,String> register(Model.Registration c) {
    validatePassword(c.password());
    String name=validateFullName(c.fullName());
    if (verificationRequired() && !mail.configured()) unavailable();
    UUID id=UUID.randomUUID();
    db.update("insert into app_user(id,email,password_hash,full_name) values(?,?,?,?)", id,
        AccountEmail.normalize(c.email()), passwords.encode(c.password()),name);
    if (mail.configured()) sendToken(id,"VERIFY");
    return Map.of("message","We sent a verification link. Verify your email before continuing to Dagrion.");
  }
  @Transactional
  public Map<String,String> login(Model.Credentials c) {
    var users=db.queryForList("select * from app_user where email=? for update", AccountEmail.normalize(c.email()));
    String hash=users.isEmpty() ? dummyHash : (String)users.getFirst().get("password_hash");
    boolean valid=passwords.matches(c.password(), hash==null ? dummyHash : hash);
    if(users.isEmpty() || hash==null || !valid) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid email or password");
    var user=users.getFirst();
    if(verificationRequired() && !Boolean.TRUE.equals(user.get("email_verified")))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Verify your email before logging in");
    return session((UUID)user.get("id"));
  }
  Map<String,String> session(UUID id) {
    if (!Boolean.TRUE.equals(db.queryForObject("select email_verified from app_user where id=?",Boolean.class,id)))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Verify your email before logging in");
    var now=Instant.now(); UUID session=UUID.randomUUID();
    db.update("delete from auth_session where user_id=? and expires_at<=clock_timestamp()",id);
    db.update("insert into auth_session(id,user_id,expires_at) values(?,?,?)",session,id,java.sql.Timestamp.from(now.plusSeconds(3600)));
    var claims=JwtClaimsSet.builder().issuer("dagrion").subject(id.toString()).id(session.toString())
        .issuedAt(now).expiresAt(now.plusSeconds(3600)).build();
    return Map.of("token",encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims)).getTokenValue());
  }
  void unavailable() {throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Email delivery is not configured");}
  @Transactional
  public void requestEmail(String email, String purpose) {
    if(!mail.configured()) unavailable();
    var users=db.queryForList("select id,email_verified from app_user where email=? for update",AccountEmail.normalize(email));
    if(!users.isEmpty() && !(purpose.equals("VERIFY") && Boolean.TRUE.equals(users.getFirst().get("email_verified")))) {
      UUID id=(UUID)users.getFirst().get("id");
      try {
        sendToken(id,purpose);
      } catch (ResponseStatusException failure) {
        if(failure.getStatusCode()!=HttpStatus.SERVICE_UNAVAILABLE) throw failure;
        // Keep public responses identical for known and unknown addresses during provider outages.
        db.update("delete from account_token where user_id=? and purpose=?",id,purpose);
        org.slf4j.LoggerFactory.getLogger(AccountService.class).warn("Account email delivery unavailable");
      }
    }
  }
  void sendToken(UUID id,String purpose) {
    String token=issueToken(id,purpose,1800);
    String route=purpose.equals("RESET") ? "reset" : "verify";
    mail.send(db.queryForObject("select email from app_user where id=?",String.class,id),
        purpose.equals("RESET") ? "Reset your Dagrion password" : "Verify your Dagrion email",
        "Open this one-time link within 30 minutes:\n"+env.getProperty("PUBLIC_APP_URL","http://localhost:3000")+
        "/#"+route+"="+token+"\nIf you did not request this, ignore this email.");
  }
  String issueToken(UUID id,String purpose,int seconds) {
    db.update("delete from account_token where user_id=? and purpose=?",id,purpose);
    String token=randomToken();
    db.update("insert into account_token(token_hash,user_id,purpose,expires_at) values(?,?,?,clock_timestamp()+(? * interval '1 second'))",Json.hash(token),id,purpose,seconds);
    return token;
  }
  UUID consume(String token,String purpose) {
    // Lock the account before tokens: password reset/login/logout-all share this lock order.
    var ids=db.queryForList("select user_id from account_token where token_hash=? and purpose=?",UUID.class,Json.hash(token),purpose);
    if(ids.isEmpty()) throw invalidToken();
    UUID user=db.queryForObject("select id from app_user where id=? for update",UUID.class,ids.getFirst());
    int changed=db.update("delete from account_token where token_hash=? and purpose=? and expires_at>clock_timestamp()",Json.hash(token),purpose);
    if(changed!=1) throw invalidToken();
    return user;
  }
  ResponseStatusException invalidToken() {return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Link is invalid or expired. Request a new link.");}
  @Transactional
  public void reset(String token,String password) {
    validatePassword(password);
    UUID id=consume(token,"RESET");
    db.update("update app_user set password_hash=? where id=?",passwords.encode(password),id);
    revokeAll(id); db.update("delete from account_token where user_id=?",id);
  }
  @Transactional
  public void verify(String token) {db.update("update app_user set email_verified=true where id=?",consume(token,"VERIFY"));}
  @Transactional
  public void changePassword(UUID id,UUID session,String current,String next) {
    validatePassword(next);
    String hash=db.queryForObject("select password_hash from app_user where id=? for update",String.class,id);
    if(hash==null || !passwords.matches(current,hash)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Current password is incorrect; OAuth accounts can set a password using the email reset flow.");
    if(passwords.matches(next,hash)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"New password must be different from your current password.");
    // Recheck under the account lock: a request authenticated before revocation must not revive a session.
    if(session==null || db.queryForObject("select count(*) from auth_session where id=? and user_id=? and expires_at>clock_timestamp()",Integer.class,session,id)!=1)
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    db.update("update app_user set password_hash=? where id=?",passwords.encode(next),id);
    db.update("delete from auth_session where user_id=? and id<>?",id,session);
    db.update("delete from account_token where user_id=?",id);
  }
  @Transactional
  public void revokeOthers(UUID id,UUID session) {
    db.queryForObject("select id from app_user where id=? for update",UUID.class,id);
    if(session==null || db.queryForObject("select count(*) from auth_session where id=? and user_id=? and expires_at>clock_timestamp()",Integer.class,session,id)!=1)
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    db.update("delete from auth_session where user_id=? and id<>?",id,session);
    db.update("delete from account_token where user_id=? and purpose='LOGIN'",id);
  }
  @Transactional
  public void revokeAll(UUID id) {
    db.queryForObject("select id from app_user where id=? for update",UUID.class,id);
    db.update("delete from auth_session where user_id=?",id);
    db.update("delete from account_token where user_id=? and purpose='LOGIN'",id);
  }
  @Transactional
  public String oauth(String provider,String subject,String email,boolean verified) {
    if(!verified || email==null || email.isBlank()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Provider must supply a verified email address");
    email=AccountEmail.normalize(email);
    db.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))","oauth:"+email);
    var known=db.queryForList("select user_id from oauth_identity where provider=? and subject=?",UUID.class,provider,subject);
    UUID id;
    if(!known.isEmpty()) id=known.getFirst();
    else {
      var users=db.queryForList("select id,email_verified from app_user where email=? for update",email);
      if(!users.isEmpty() && !Boolean.TRUE.equals(users.getFirst().get("email_verified")))
        throw new ResponseStatusException(HttpStatus.CONFLICT,"Verify the existing account email before connecting this provider");
      id=users.isEmpty() ? UUID.randomUUID() : (UUID)users.getFirst().get("id");
      if(users.isEmpty()) db.update("insert into app_user(id,email,email_verified) values(?,?,true)",id,email);
      db.update("insert into oauth_identity(provider,subject,user_id) values(?,?,?)",provider,subject,id);
    }
    db.queryForObject("select id from app_user where id=? for update",UUID.class,id);
    return issueToken(id,"LOGIN",60);
  }
  @Transactional
  public Map<String,String> exchange(String token) {return session(consume(token,"LOGIN"));}
}
