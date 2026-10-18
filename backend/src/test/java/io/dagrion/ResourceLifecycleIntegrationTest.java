package io.dagrion;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@Testcontainers
@SpringBootTest(properties={"dagrion.scheduler=false","dagrion.messaging=false",
    "dagrion.jwt-secret=lifecycle-test-secret-32-characters-long",
    "dagrion.worker-secret=lifecycle-test-worker-32-characters-long"})
class ResourceLifecycleIntegrationTest {
  @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16.10-alpine");
  @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url",postgres::getJdbcUrl);r.add("spring.datasource.username",postgres::getUsername);r.add("spring.datasource.password",postgres::getPassword);
  }
  @Autowired JdbcTemplate db; @Autowired ResourceSettings settings; @Autowired WorkflowService workflows;
  @Autowired Engine engine; @Autowired SchedulingService scheduling;
  UUID user,project,definition,version;
  @BeforeEach void setup() {
    db.execute("truncate app_user cascade");db.execute("truncate worker cascade");db.execute("truncate outbox,rejected_result");
    user=UUID.randomUUID();project=UUID.randomUUID();definition=UUID.randomUUID();
    db.update("insert into app_user(id,email,password_hash) values(?,?,'test-only')",user,user+"@example.test");
    db.update("insert into project(id,owner_id,name) values(?,?,'Owned')",project,user);
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Tasks')",definition,project);
    version=workflows.version(definition,new Model.VersionRequest(List.of(new Model.TaskDefinition("Task","TestTask",List.of(),new Model.RetryPolicy(2,100,2,1000),60))));
    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new Security.Identity(user,null,false),null,List.of()));
  }
  @AfterEach void clear(){SecurityContextHolder.clearContext();}
  @Test void activeRunPreventsDeletionThenTerminalGraphIsRemovedWithoutOrphans() {
    UUID run=workflows.start(project,UUID.randomUUID().toString(),new Model.StartRequest(version,Map.of()));
    scheduling.tickNext();
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->settings.delete(project,new ResourceSettings.Confirmation("DELETE")));
    engine.cancel(run);
    settings.delete(project,new ResourceSettings.Confirmation("DELETE"));
    for(String table:List.of("project","workflow_definition","workflow_version","task_definition","dependency","workflow_run","task_run","task_attempt","task_event","idempotency_key","schedule_queue","workflow_schedule","api_key","outbox"))
      assertEquals(0,db.queryForObject("select count(*) from "+table,Integer.class),table);
  }
  @Test void archiveBlocksNewWorkButPreservesVersionsAndAccountDeleteRemovesResources() {
    settings.project(project,new ResourceSettings.Project("Renamed",true));
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->workflows.start(project,UUID.randomUUID().toString(),new Model.StartRequest(version,Map.of())));
    assertEquals(1,db.queryForObject("select count(*) from workflow_version",Integer.class));
    settings.project(project,new ResourceSettings.Project("Renamed",false));
    settings.account(new ResourceSettings.Confirmation("DELETE"));
    assertEquals(0,db.queryForObject("select count(*) from app_user",Integer.class));
    assertEquals(0,db.queryForObject("select count(*) from project",Integer.class));
  }

  @Test void safeDeletionPreservesHistoryAndVersionNumbers() {
    var delete=new ResourceSettings.Confirmation("DELETE");
    settings.renameDefinition(definition,new Model.Named("Renamed definition"));
    assertEquals("Renamed definition",db.queryForObject("select name from workflow_definition where id=?",String.class,definition));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->settings.deleteDefinition(definition,delete));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->settings.deleteVersion(version,new ResourceSettings.Confirmation("wrong")));
    settings.deleteVersion(version,delete);
    UUID next=workflows.version(definition,new Model.VersionRequest(List.of(new Model.TaskDefinition("Task","TestTask",List.of(),new Model.RetryPolicy(2,100,2,1000),60))));
    assertEquals(2,db.queryForObject("select version from workflow_version where id=?",Integer.class,next));
    UUID run=workflows.start(project,UUID.randomUUID().toString(),new Model.StartRequest(next,Map.of()));engine.cancel(run);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->settings.deleteVersion(next,delete));
    assertEquals(1,db.queryForObject("select count(*) from workflow_run where id=?",Integer.class,run));
    UUID empty=UUID.randomUUID();db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Unused')",empty,project);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->settings.deleteDefinition(empty,new ResourceSettings.Confirmation("wrong")));
    settings.deleteDefinition(empty,delete);
    assertEquals(0,db.queryForObject("select count(*) from workflow_definition where id=?",Integer.class,empty));
  }
  @Test void scheduledVersionsCannotBeDeletedEvenWhenScheduleDisabled() {
    db.update("insert into workflow_schedule(id,project_id,version_id,input,interval_seconds,next_fire_at,enabled) values(?,?,?,'{}',60,clock_timestamp(),false)",UUID.randomUUID(),project,version);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->settings.deleteVersion(version,new ResourceSettings.Confirmation("DELETE")));
    assertEquals(1,db.queryForObject("select count(*) from workflow_version where id=?",Integer.class,version));
  }
}
