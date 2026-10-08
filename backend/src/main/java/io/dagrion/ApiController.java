package io.dagrion;

import jakarta.validation.Valid;
import java.security.SecureRandom;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ApiController {
  final JdbcTemplate db;
  final Access access;
  final WorkflowService workflows;
  final Engine engine;
  final Json json;

  public ApiController(JdbcTemplate db, Access access, WorkflowService w, Engine e, Json j) {
    this.db = db;
    this.access = access;
    workflows = w;
    engine = e;
    json = j;
  }

  @GetMapping("/projects")
  public Object projects() {
    var id = access.identity();
    if (id.projectId() != null)
      return db.queryForList("select * from project where id=?", id.projectId());
    return db.queryForList(
        "select * from project where owner_id=? order by created_at", access.user());
  }

  @PostMapping("/projects")
  public Object project(@Valid @RequestBody Model.Named n) {
    UUID user = access.user(), id = UUID.randomUUID();
    db.update("insert into project(id,owner_id,name) values(?,?,?)", id, user, n.name());
    return Map.of("id", id);
  }

  @GetMapping("/projects/{p}/keys")
  public Object keys(@PathVariable UUID p) {
    access.owner(p);
    return db.queryForList(
        "select id,name,created_at,revoked_at from api_key where project_id=?", p);
  }

  @PostMapping("/projects/{p}/keys")
  public Object key(@PathVariable UUID p, @Valid @RequestBody Model.Named n) {
    access.owner(p);
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    String key = "dgr_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    UUID id = UUID.randomUUID();
    db.update(
        "insert into api_key(id,project_id,name,key_hash) values(?,?,?,?)",
        id,
        p,
        n.name(),
        Json.hash(key));
    return Map.of("id", id, "key", key);
  }

  @DeleteMapping("/projects/{p}/keys/{id}")
  public void revoke(@PathVariable UUID p, @PathVariable UUID id) {
    access.owner(p);
    db.update("update api_key set revoked_at=now() where id=? and project_id=?", id, p);
  }

  @GetMapping("/projects/{p}/definitions")
  public Object definitions(@PathVariable UUID p) {
    access.project(p);
    return db.queryForList(
        "select * from workflow_definition where project_id=? order by created_at desc", p);
  }

  @PostMapping("/projects/{p}/definitions")
  public Object definition(@PathVariable UUID p, @Valid @RequestBody Model.Named n) {
    access.project(p);
    UUID id = UUID.randomUUID();
    db.update("insert into workflow_definition(id,project_id,name) values(?,?,?)", id, p, n.name());
    return Map.of("id", id);
  }

  @PostMapping("/definitions/{id}/versions")
  public Object version(@PathVariable UUID id, @Valid @RequestBody Model.VersionRequest request) {
    access.definition(id);
    return Map.of("id", workflows.version(id, request));
  }

  @GetMapping("/definitions/{id}/versions")
  public Object versions(@PathVariable UUID id) {
    access.definition(id);
    return db.queryForList(
        "select * from workflow_version where definition_id=? order by version desc", id);
  }

  @GetMapping("/versions/{id}")
  public Object version(@PathVariable UUID id) {
    access.definition(
        db.queryForObject("select definition_id from workflow_version where id=?", UUID.class, id));
    return Map.of(
        "tasks",
        db.queryForList("select * from task_definition where version_id=?", id),
        "dependencies",
        db.queryForList("select * from dependency where version_id=?", id));
  }

  @PostMapping("/projects/{p}/runs")
  public Object start(
      @PathVariable UUID p,
      @RequestHeader("Idempotency-Key") String key,
      @Valid @RequestBody Model.StartRequest r) {
    access.project(p);
    if (key.startsWith("replay:") || key.startsWith("schedule:"))
      throw new IllegalArgumentException("Reserved idempotency namespace");
    return Map.of("id", workflows.start(p, key, r));
  }

  @GetMapping("/projects/{p}/runs")
  public Object runs(@PathVariable UUID p, @RequestParam(defaultValue = "0") int offset) {
    access.project(p);
    return db.queryForList(
        "select id,project_id,version_id,status,created_at,finished_at from workflow_run where"
            + " project_id=? order by created_at desc limit 100 offset ?",
        p,
        Math.max(0, offset));
  }

  @GetMapping("/runs/{id}")
  public Object run(@PathVariable UUID id) {
    access.run(id);
    var run = db.queryForMap("select * from workflow_run where id=?", id);
    run.put("input", json.read(run.get("input").toString(), Map.class));
    var tasks =
        db.queryForList("select * from task_run where run_id=? order by created_at,task_key", id);
    for (var t : tasks)
      if (t.get("output") != null)
        t.put("output", json.read(t.get("output").toString(), Map.class));
    run.put("tasks", tasks);
    run.put(
        "dependencies",
        db.queryForList("select * from dependency where version_id=?", run.get("version_id")));
    return run;
  }

  @GetMapping("/tasks/{id}/attempts")
  public Object attempts(@PathVariable UUID id) {
    access.run(db.queryForObject("select run_id from task_run where id=?", UUID.class, id));
    var rows =
        db.queryForList("select * from task_attempt where task_run_id=? order by number", id);
    for (var r : rows)
      if (r.get("output") != null)
        r.put("output", json.read(r.get("output").toString(), Map.class));
    return rows;
  }

  @PostMapping("/runs/{id}/cancel")
  public void cancel(@PathVariable UUID id) {
    access.run(id);
    engine.cancel(id);
  }

  @GetMapping("/projects/{p}/dead-letters")
  public Object dead(@PathVariable UUID p) {
    access.project(p);
    return db.queryForList(
        "select t.* from task_run t join workflow_run r on r.id=t.run_id where r.project_id=? and"
            + " t.status='DEAD_LETTERED' order by t.finished_at desc limit 100",
        p);
  }

  @GetMapping("/workers")
  public Object workers() {
    access.user();
    var rows = db.queryForList("select * from worker order by id");
    for (var r : rows)
      r.put("supported_types", json.read(r.get("supported_types").toString(), List.class));
    return rows;
  }

  @PostMapping("/runs/{id}/retry")
  public Object replay(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key) {
    access.run(id);
    return Map.of("id", workflows.replay(id, key));
  }

  @GetMapping("/projects/{p}/schedules")
  public Object schedules(@PathVariable UUID p) {
    access.project(p);
    return db.queryForList(
        "SELECT id,version_id,interval_seconds,next_fire_at,enabled FROM workflow_schedule WHERE"
            + " project_id=?",
        p);
  }

  @PostMapping("/projects/{p}/schedules")
  public Object schedule(@PathVariable UUID p, @Valid @RequestBody Model.ScheduleRequest request) {
    access.project(p);
    if (db.queryForObject(
            "SELECT count(*) FROM workflow_version v JOIN workflow_definition d ON"
                + " d.id=v.definition_id WHERE v.id=? AND d.project_id=?",
            Integer.class,
            request.versionId(),
            p)
        != 1) {
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.NOT_FOUND);
    }
    String input = json.write(request.input());
    if (input.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65536)
      throw new IllegalArgumentException("Input too large");
    UUID id = UUID.randomUUID();
    db.update(
        "INSERT INTO"
            + " workflow_schedule(id,project_id,version_id,input,interval_seconds,next_fire_at)"
            + " VALUES(?,?,?,?::jsonb,?,?)",
        id,
        p,
        request.versionId(),
        input,
        request.intervalSeconds(),
        java.sql.Timestamp.from(request.firstFireAt()));
    return Map.of("id", id);
  }

  @DeleteMapping("/projects/{p}/schedules/{id}")
  public void disableSchedule(@PathVariable UUID p, @PathVariable UUID id) {
    access.project(p);
    db.update("UPDATE workflow_schedule SET enabled=false WHERE id=? AND project_id=?", id, p);
  }
}
