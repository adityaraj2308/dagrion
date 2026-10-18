package io.dagrion;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@Testcontainers @AutoConfigureMockMvc
@SpringBootTest(properties={"dagrion.scheduler=false","dagrion.messaging=false",
    "dagrion.jwt-secret=account-test-only-secret-32-characters-long",
    "dagrion.worker-secret=account-test-only-worker-32-characters-long","AUTH_RATE_PER_MINUTE=10000"})
@Import(AccountIntegrationTest.MailConfig.class)
class AccountIntegrationTest {
  @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16.10-alpine");
  @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url",postgres::getJdbcUrl);r.add("spring.datasource.username",postgres::getUsername);r.add("spring.datasource.password",postgres::getPassword);
  }
  static class Mail implements AccountMail {
    String last;
    public boolean configured(){return true;}
    public void send(String to,String subject,String text){last=text;}
    String token(){return last.split("=")[1].split("\\n")[0];}
  }
  @TestConfiguration static class MailConfig {@Bean @Primary Mail mail(){return new Mail();}}
  @Autowired AccountService accounts; @Autowired JdbcTemplate db; @Autowired MockMvc mvc;
  @Autowired Mail mail; @Autowired Json json;
  String email,password,token; UUID user;
  @BeforeEach void setup() {
    db.execute("truncate app_user cascade"); db.execute("truncate worker cascade"); db.execute("truncate outbox,rejected_result");
    email=UUID.randomUUID()+"@example.test"; password=UUID.randomUUID().toString();
    accounts.register(new Model.Registration("Test Account",email,password));
    accounts.verify(mail.token());
    token=accounts.login(new Model.Credentials(email,password)).get("token");
    user=db.queryForObject("select id from app_user where email=?",UUID.class,email);
  }
  @Test void newAccountIsEmptyAndLoginRequiresPassword() throws Exception {
    mvc.perform(get("/api/projects").header("Authorization","Bearer "+token)).andExpect(status().isOk()).andExpect(content().json("[]"));
    assertNotNull(accounts.login(new Model.Credentials(email,password)).get("token"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.login(new Model.Credentials(email,"incorrect-password")));
  }
  @Test void verificationAndResetAreHashedExpiringAndSingleUse() throws Exception {
    accounts.requestEmail(email,"VERIFY");
    db.update("update app_user set email_verified=false where id=?",user);
    accounts.requestEmail(email,"VERIFY");
    String verification=mail.token(); accounts.verify(verification);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.verify(verification));
    accounts.requestEmail(email,"RESET"); String reset=mail.token();
    assertEquals(Json.hash(reset),db.queryForObject("select token_hash from account_token where purpose='RESET'",String.class));
    db.update("update account_token set expires_at=clock_timestamp()-interval '1 second'");
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.reset(reset,password));
    accounts.requestEmail(email,"RESET"); String valid=mail.token(); String next=UUID.randomUUID().toString();
    accounts.reset(valid,next);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.reset(valid,password));
    mvc.perform(get("/api/projects").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    assertNotNull(accounts.login(new Model.Credentials(email,next)).get("token"));
  }
  @Test void ownershipKeysArchiveAndDeletion() throws Exception {
    UUID project=UUID.randomUUID(),definition=UUID.randomUUID(),version=UUID.randomUUID();
    db.update("insert into project(id,owner_id,name) values(?,?,'Owned project')",project,user);
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Tasks')",definition,project);
    db.update("insert into workflow_version(id,definition_id,version) values(?,?,1)",version,definition);
    String otherEmail=UUID.randomUUID()+"@example.test",otherPassword=UUID.randomUUID().toString();
    accounts.register(new Model.Registration("Test Account",otherEmail,otherPassword));accounts.verify(mail.token());
    String other=accounts.login(new Model.Credentials(otherEmail,otherPassword)).get("token");
    for(String path:List.of("/projects/"+project+"/runs","/projects/"+project+"/dead-letters","/projects/"+project+"/schedules","/projects/"+project+"/definitions","/projects/"+project+"/keys","/definitions/"+definition+"/versions","/versions/"+version,"/projects/"+project+"/metrics"))
      mvc.perform(get("/api"+path).header("Authorization","Bearer "+other)).andExpect(status().isNotFound());
    mvc.perform(patch("/api/definitions/"+definition).header("Authorization","Bearer "+other).contentType("application/json").content("{\"name\":\"Forbidden\"}")).andExpect(status().isNotFound());
    for(String path:List.of("/definitions/"+definition,"/versions/"+version))
      mvc.perform(delete("/api"+path).header("Authorization","Bearer "+other).contentType("application/json").content("{\"confirmation\":\"DELETE\"}")).andExpect(status().isNotFound());
    mvc.perform(patch("/api/versions/"+version).header("Authorization","Bearer "+token).contentType("application/json").content("{\"archived\":true}")).andExpect(status().isOk());
    mvc.perform(get("/api/definitions/"+definition+"/versions").header("Authorization","Bearer "+token)).andExpect(content().json("[]"));
    mvc.perform(get("/api/definitions/"+definition+"/versions?includeArchived=true").header("Authorization","Bearer "+token)).andExpect(jsonPath("$[0].id").value(version.toString()));
    var result=mvc.perform(post("/api/projects/"+project+"/keys").header("Authorization","Bearer "+token).contentType("application/json").content("{\"name\":\"Application\"}")).andReturn();
    var key=json.read(result.getResponse().getContentAsString(),Map.class);
    mvc.perform(get("/api/projects/"+project+"/runs").header("X-API-Key",key.get("key"))).andExpect(status().isOk());
    mvc.perform(delete("/api/projects/"+project+"/keys/"+key.get("id")).header("Authorization","Bearer "+token)).andExpect(status().isOk());
    mvc.perform(get("/api/projects/"+project+"/runs").header("X-API-Key",key.get("key"))).andExpect(status().isUnauthorized());
    mvc.perform(delete("/api/projects/"+project).header("Authorization","Bearer "+token).contentType("application/json").content("{\"confirmation\":\"wrong\"}")).andExpect(status().isBadRequest());
    mvc.perform(delete("/api/projects/"+project).header("Authorization","Bearer "+token).contentType("application/json").content("{\"confirmation\":\"DELETE\"}")).andExpect(status().isOk());
    assertEquals(0,db.queryForObject("select count(*) from workflow_version where id=?",Integer.class,version));
    assertEquals(0,db.queryForObject("select count(*) from api_key where project_id=?",Integer.class,project));
  }
  @Test void oauthCannotLinkUnverifiedExistingEmailAndHandoffIsOneTime() {
    db.update("update app_user set email_verified=false where id=?",user);accounts.requestEmail(email,"VERIFY");
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.oauth("google","subject",email,true));
    accounts.verify(mail.token());
    String handoff=accounts.oauth("google","subject",email,true);
    assertNotNull(accounts.exchange(handoff).get("token"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.exchange(handoff));
    assertEquals(user,db.queryForObject("select user_id from oauth_identity where provider='google'",UUID.class));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.oauth("github","unverified",email,false));
  }
  @Test void passwordChangeKeepsCurrentSessionAndRevokesOthers() throws Exception {
    String a=accounts.login(new Model.Credentials(email,password)).get("token");
    String b=accounts.login(new Model.Credentials(email,password)).get("token");
    String next=UUID.randomUUID().toString();
    mvc.perform(post("/api/auth/change-password").header("Authorization","Bearer "+a)
        .contentType("application/json").content(json.write(Map.of("currentPassword",password,"password",next))))
        .andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+a)).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+b)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    assertNotNull(accounts.login(new Model.Credentials(email,next)).get("token"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.login(new Model.Credentials(email,password)));
    mvc.perform(post("/api/auth/logout-all").header("Authorization","Bearer "+a)).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+a)).andExpect(status().isUnauthorized());
  }
  @Test void samePasswordIsRejectedWithoutRevokingEitherSession() throws Exception {
    String second=accounts.login(new Model.Credentials(email,password)).get("token");
    mvc.perform(post("/api/auth/change-password").header("Authorization","Bearer "+token)
        .contentType("application/json").content(json.write(Map.of("currentPassword",password,"password",password))))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("New password must be different from your current password."));
    for(String session:List.of(token,second)) mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+session)).andExpect(status().isOk());
  }
  @Test void logoutRevokesOnlyTheRequestedSession() throws Exception {
    String second=accounts.login(new Model.Credentials(email,password)).get("token");
    mvc.perform(post("/api/auth/logout").header("Authorization","Bearer "+token)).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+second)).andExpect(status().isOk());
  }
  @Test void archivedProjectRejectsAllCreationAndRestoreReenablesIt() throws Exception {
    UUID p=UUID.randomUUID(),d=UUID.randomUUID();
    db.update("insert into project(id,owner_id,name) values(?,?,'Archive test')",p,user);
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Pipeline')",d,p);
    String spec="""
        {"tasks":[{"key":"hash","type":"Sha256Text","dependsOn":[],"retry":{"maxAttempts":3,"initialDelay":100,"multiplier":2,"maxDelay":1000,"jitter":0},"timeoutSeconds":30}]}
        """;
    var result=mvc.perform(post("/api/definitions/"+d+"/versions").header("Authorization","Bearer "+token).contentType("application/json").content(spec)).andExpect(status().isOk()).andReturn();
    String version=json.read(result.getResponse().getContentAsString(),Map.class).get("id").toString();
    Map<String,String> requests=new LinkedHashMap<>();
    requests.put("/projects/"+p+"/keys",json.write(Map.of("name","Application")));
    requests.put("/projects/"+p+"/definitions",json.write(Map.of("name","Another definition")));
    requests.put("/definitions/"+d+"/versions",spec);
    requests.put("/projects/"+p+"/runs",json.write(Map.of("versionId",version,"input",Map.of())));
    requests.put("/projects/"+p+"/schedules",json.write(Map.of("versionId",version,"input",Map.of(),"intervalSeconds",60,"firstFireAt","2099-01-01T00:00:00Z")));
    mvc.perform(patch("/api/projects/"+p).header("Authorization","Bearer "+token).contentType("application/json").content(json.write(Map.of("name","Archive test","archived",true)))).andExpect(status().isOk());
    for(var entry:requests.entrySet()) mvc.perform(post("/api"+entry.getKey()).header("Authorization","Bearer "+token).header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(entry.getValue()))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("Archived projects are read-only. Restore the project before creating new resources."));
    assertEquals(0,db.queryForObject("select count(*) from api_key where project_id=?",Integer.class,p));
    assertEquals(1,db.queryForObject("select count(*) from workflow_version where definition_id=?",Integer.class,d));
    for(String path:List.of("/projects/"+p+"/definitions","/definitions/"+d+"/versions","/versions/"+version))
      mvc.perform(get("/api"+path).header("Authorization","Bearer "+token)).andExpect(status().isOk());
    mvc.perform(patch("/api/projects/"+p).header("Authorization","Bearer "+token).contentType("application/json").content(json.write(Map.of("name","Archive test","archived",false)))).andExpect(status().isOk());
    for(var entry:requests.entrySet()) mvc.perform(post("/api"+entry.getKey()).header("Authorization","Bearer "+token).header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(entry.getValue())).andExpect(status().isOk());
  }
  @Test void privateWorkersAreNotGloballyVisibleAndMalformedDefinitionsFail() throws Exception {
    db.update("insert into worker(id,supported_types,status) values('private','[]','ONLINE')");
    mvc.perform(get("/api/workers").header("Authorization","Bearer "+token)).andExpect(content().json("[]"));
    UUID p=UUID.randomUUID(),d=UUID.randomUUID();
    db.update("insert into project(id,owner_id,name) values(?,?,'Validation')",p,user);
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Validation')",d,p);
    for(String body:List.of("{", "{\"tasks\":[]}")) mvc.perform(post("/api/definitions/"+d+"/versions").header("Authorization","Bearer "+token).contentType("application/json").content(body)).andExpect(status().isBadRequest());
  }
  @Test void registrationRequiresFullNameAndProfileCanBeUpdated() throws Exception {
    String newEmail=UUID.randomUUID()+"@example.test";
    for(String name:List.of("", " ", "a".repeat(121)))
      mvc.perform(post("/api/auth/register").contentType("application/json").content(json.write(Map.of("fullName",name,"email",newEmail,"password","a".repeat(10))))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/auth/register").contentType("application/json").content(json.write(Map.of("fullName","Aditya Raj","email",newEmail,"password","a".repeat(9))))).andExpect(status().isBadRequest());
    var result=mvc.perform(post("/api/auth/register").contentType("application/json").content(json.write(Map.of("fullName","  Aditya Raj  ","email",newEmail,"password","a".repeat(10))))).andExpect(status().isOk()).andReturn();
    assertFalse(json.read(result.getResponse().getContentAsString(),Map.class).containsKey("token"));
    accounts.verify(mail.token());
    String session=accounts.login(new Model.Credentials(newEmail,"a".repeat(10))).get("token");
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+session)).andExpect(jsonPath("$.full_name").value("Aditya Raj"));
    mvc.perform(patch("/api/auth/me").header("Authorization","Bearer "+session).contentType("application/json").content(json.write(Map.of("fullName","  李 明  ")))).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+session)).andExpect(jsonPath("$.full_name").value("李 明"));
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(jsonPath("$.full_name").value("Test Account"));
    mvc.perform(patch("/api/auth/me").header("Authorization","Bearer "+session).contentType("application/json").content("{\"fullName\":\" \"}")).andExpect(status().isBadRequest());
  }
  @Test void explicitLogoutOthersRetainsCaller() throws Exception {
    String other=accounts.login(new Model.Credentials(email,password)).get("token");
    mvc.perform(post("/api/auth/logout-others").header("Authorization","Bearer "+token)).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isOk());
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+other)).andExpect(status().isUnauthorized());
  }

  @Test void verificationIsMandatoryIncludingLegacySessionsAndKeys() throws Exception {
    UUID p=UUID.randomUUID();String key=AccountService.randomToken();
    db.update("insert into project(id,owner_id,name) values(?,?,'Legacy')",p,user);
    db.update("insert into api_key(id,project_id,name,key_hash) values(?,?,'Legacy',?)",UUID.randomUUID(),p,Json.hash(key));
    db.update("update app_user set email_verified=false where id=?",user);
    mvc.perform(post("/api/auth/login").contentType("application/json").content(json.write(Map.of("email",email,"password",password))))
      .andExpect(status().isForbidden());
    for(String path:List.of("/api/auth/me","/api/projects","/api/workers","/api/projects/"+p+"/metrics"))
      mvc.perform(get(path).header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/projects/"+p+"/runs").header("X-API-Key",key)).andExpect(status().isUnauthorized());
    accounts.requestEmail(email,"VERIFY");String old=mail.token();accounts.requestEmail(email,"VERIFY");String current=mail.token();
    assertNotEquals(old,current);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.verify(old));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.verify("invalid"));
    db.update("update account_token set expires_at=clock_timestamp()-interval '1 second' where user_id=?",user);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->accounts.verify(current));
    accounts.requestEmail(email,"VERIFY");accounts.verify(mail.token());
    String verified=accounts.login(new Model.Credentials(email,password)).get("token");
    mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+verified)).andExpect(status().isOk()).andExpect(jsonPath("$.email_verified").value(true));
  }
  @Test void registrationNormalizesEmailAndCreatesNoSession() throws Exception {
    String address="Case-"+UUID.randomUUID()+"@example.test";
    mvc.perform(post("/api/auth/register").contentType("application/json").content(json.write(Map.of("fullName","Test Name","email","  "+address+"  ","password","abcdefghij"))))
      .andExpect(status().isOk()).andExpect(jsonPath("$.token").doesNotExist());
    UUID id=db.queryForObject("select id from app_user where email=?",UUID.class,address.toLowerCase(Locale.ROOT));
    assertFalse(db.queryForObject("select email_verified from app_user where id=?",Boolean.class,id));
    assertEquals(0,db.queryForObject("select count(*) from auth_session where user_id=?",Integer.class,id));
    for(String invalid:List.of("bad", "a@", "a@@example.test", "a b@example.test", "a@localhost"))
      mvc.perform(post("/api/auth/register").contentType("application/json").content(json.write(Map.of("fullName","Test Name","email",invalid,"password","abcdefghij"))))
        .andExpect(status().isBadRequest());
  }
}
