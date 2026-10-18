package io.dagrion;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@Testcontainers
class MigrationIntegrationTest {
  @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:16.10-alpine");
  Flyway flyway(String target) {
    return Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword())
        .locations("classpath:db/migration").cleanDisabled(false).target(target).load();
  }
  JdbcTemplate db() {return new JdbcTemplate(new DriverManagerDataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()));}
  @BeforeEach void clean(){flyway("latest").clean();}
  @Test void completelyFreshDatabaseAppliesAllMigrations() {
    var result=flyway("latest").migrate(); assertEquals(7,result.migrationsExecuted);
    var db=db();
    for(String table:new String[]{"auth_session","account_token","oauth_identity"})
      assertEquals(0,db.queryForObject("select count(*) from "+table,Integer.class));
    assertEquals(3,db.queryForObject("select count(*) from information_schema.columns where table_schema='public' and ((table_name in ('project','workflow_version') and column_name='archived_at') or (table_name='api_key' and column_name='last_used_at'))",Integer.class));
    flyway("latest").validate();
    assertEquals(0,flyway("latest").migrate().migrationsExecuted);
  }
  @Test void previousV3SchemaUpgradesWithoutReplacingUserData() {
    assertEquals(3,flyway("3").migrate().migrationsExecuted);
    var db=db(); UUID user=UUID.randomUUID(),project=UUID.randomUUID(),definition=UUID.randomUUID(),version=UUID.randomUUID();
    db.update("insert into app_user(id,email,password_hash) values(?,?,'test-only-hash')",user,user+"@example.test");
    db.update("insert into project(id,owner_id,name) values(?,?,'Retained')",project,user);
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Retained')",definition,project);
    db.update("insert into workflow_version(id,definition_id,version) values(?,?,1)",version,definition);
    assertEquals(4,flyway("latest").migrate().migrationsExecuted);
    assertEquals("test-only-hash",db.queryForObject("select password_hash from app_user where id=?",String.class,user));
    assertFalse(db.queryForObject("select email_verified from app_user where id=?",Boolean.class,user));
    assertNull(db.queryForMap("select archived_at from workflow_version where id=?",version).get("archived_at"));
    assertEquals("Retained",db.queryForObject("select name from project where id=?",String.class,project));
    assertEquals(1,db.queryForObject("select last_version from workflow_definition where id=?",Integer.class,definition));
    flyway("latest").validate();
  }
  @Test void v5AccountsUpgradeWithNullableFullName() {
    flyway("5").migrate(); UUID user=UUID.randomUUID();
    db().update("insert into app_user(id,email,password_hash) values(?,?,'test-only')",user,user+"@example.test");
    assertEquals(2,flyway("latest").migrate().migrationsExecuted);
    assertNull(db().queryForMap("select full_name from app_user where id=?",user).get("full_name"));
    db().update("update app_user set full_name=? where id=?","李 明",user);
    assertEquals("李 明",db().queryForObject("select full_name from app_user where id=?",String.class,user));
    flyway("latest").validate();
  }

  @Test void v6UpgradeInitializesPublicationHighWatermark() {
    flyway("6").migrate();var db=db();UUID user=UUID.randomUUID(),project=UUID.randomUUID(),definition=UUID.randomUUID();
    db.update("insert into app_user(id,email,password_hash) values(?,?,'test-only')",user,user+"@example.test");
    db.update("insert into project(id,owner_id,name) values(?,?,'Retained')",project,user);
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,'Retained')",definition,project);
    db.update("insert into workflow_version(id,definition_id,version) values(?,?,7)",UUID.randomUUID(),definition);
    assertEquals(1,flyway("latest").migrate().migrationsExecuted);
    assertEquals(7,db.queryForObject("select last_version from workflow_definition where id=?",Integer.class,definition));
    flyway("latest").validate();
  }
}
