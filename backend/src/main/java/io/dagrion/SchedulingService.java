package io.dagrion;

import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SchedulingService {
  private final JdbcTemplate db;
  private final Json json;
  private final WorkQueue queue;
  private final TaskLifecycle lifecycle;

  public SchedulingService(JdbcTemplate db, Json json, WorkQueue queue, TaskLifecycle lifecycle) {
    this.db = db;
    this.json = json;
    this.queue = queue;
    this.lifecycle = lifecycle;
  }

  @Transactional
  public boolean tickNext() {
    var rows =
        db.queryForList(
            """
            SELECT r.* FROM schedule_queue q JOIN workflow_run r ON r.id=q.run_id
            WHERE q.due_at<=statement_timestamp() ORDER BY q.due_at,q.run_id
            LIMIT 1 FOR UPDATE OF r SKIP LOCKED
            """);
    if (rows.isEmpty()) return false;
    progress(rows.getFirst());
    return true;
  }

  @Transactional
  public void tick(UUID run) {
    var rows = db.queryForList("SELECT * FROM workflow_run WHERE id=? FOR UPDATE SKIP LOCKED", run);
    if (!rows.isEmpty()) progress(rows.getFirst());
  }

  private void progress(Map<String, Object> run) {
    UUID runId = (UUID) run.get("id");
    if (!"RUNNING".equals(run.get("status"))) return;
    Timestamp now = db.queryForObject("SELECT clock_timestamp()", Timestamp.class);
    if (((Timestamp) run.get("scheduled_at")).after(now)) return;
    if (run.get("deadline") != null && !((Timestamp) run.get("deadline")).after(now)) {
      lifecycle.cancelTasks(runId);
      db.update(
          "UPDATE task_run SET error='Workflow deadline exceeded' WHERE run_id=? AND"
              + " status='CANCELLED'",
          runId);
      lifecycle.terminal(runId, "FAILED");
      return;
    }
    var expired =
        db.queryForList(
            """
            SELECT t.*,d.max_attempts,d.initial_delay_ms,d.multiplier,d.max_delay_ms,d.jitter
            FROM task_run t JOIN task_definition d ON d.version_id=? AND d.task_key=t.task_key
            WHERE t.run_id=? AND t.status IN ('DISPATCHED','RUNNING')
            AND (t.lease_until<=clock_timestamp() OR t.deadline<=clock_timestamp())
            """,
            run.get("version_id"),
            runId);
    for (var task : expired) {
      UUID id = (UUID) task.get("id");
      if ("DISPATCHED".equals(task.get("status"))) {
        // Infrastructure redispatch reuses the unclaimed attempt. No application budget is spent.
        db.update(
            "UPDATE task_run SET lease_until=clock_timestamp()+interval '30 seconds' WHERE id=?",
            id);
        db.update(
            """
            INSERT INTO outbox(topic,message_key,payload)
            SELECT topic,message_key,payload FROM outbox WHERE message_key=?
            ORDER BY id DESC LIMIT 1
            """,
            id.toString());
        continue;
      }
      lifecycle.move(id, TaskState.RUNNING, TaskState.TIMED_OUT);
      db.update(
          """
          UPDATE task_attempt SET status='TIMED_OUT',failure_kind='LEASE_OR_TIMEOUT',
          error='Lease or execution deadline expired',finished_at=clock_timestamp() WHERE id=?
          """,
          task.get("current_attempt"));
      lifecycle.retry(task, TaskState.TIMED_OUT, "Lease or execution deadline expired", true);
    }
    lifecycle.finish(runId);
    if (!"RUNNING"
        .equals(
            db.queryForObject("SELECT status FROM workflow_run WHERE id=?", String.class, runId)))
      return;

    // One set-based dependency check replaces V1's per-task dependency SELECTs.
    db.update(
        """
        WITH eligible AS (
            SELECT t.id,t.status,d.delay_ms FROM task_run t
            JOIN task_definition d ON d.version_id=? AND d.task_key=t.task_key
            WHERE t.run_id=? AND ((t.status='RETRY_WAIT' AND t.available_at<=clock_timestamp())
              OR (t.status='PENDING' AND NOT EXISTS (
                SELECT 1 FROM dependency dep JOIN task_run parent
                  ON parent.run_id=t.run_id AND parent.task_key=dep.depends_on
                WHERE dep.version_id=d.version_id AND dep.task_key=t.task_key AND parent.status<>'SUCCEEDED')))
        ), changed AS (
            UPDATE task_run t SET status='READY',ready_at=clock_timestamp(),
              available_at=CASE WHEN e.status='PENDING'
                THEN clock_timestamp()+(e.delay_ms * interval '1 millisecond') ELSE t.available_at END
            FROM eligible e WHERE t.id=e.id RETURNING t.id,e.status
        ) INSERT INTO task_event(task_run_id,from_state,to_state) SELECT id,status,'READY' FROM changed
        """,
        run.get("version_id"),
        runId);
    int active =
        db.queryForObject(
            "SELECT count(*) FROM task_run WHERE run_id=? AND status IN ('DISPATCHED','RUNNING')",
            Integer.class,
            runId);
    int capacity = ((Number) run.get("max_concurrency")).intValue() - active;
    var ready =
        db.queryForList(
            """
            SELECT t.*,d.type FROM task_run t JOIN task_definition d ON d.version_id=? AND d.task_key=t.task_key
            WHERE t.run_id=? AND t.status='READY' AND t.available_at<=clock_timestamp()
            ORDER BY d.priority DESC,t.available_at,t.task_key LIMIT ?
            """,
            run.get("version_id"),
            runId,
            Math.max(0, capacity));
    if (!ready.isEmpty()) {
      Map<String, Map<String, Object>> outputs = new HashMap<>();
      for (var edge :
          db.queryForList(
              """
              SELECT d.task_key,parent.task_key AS parent_key,parent.output::text AS output
              FROM dependency d JOIN task_run parent ON parent.run_id=? AND parent.task_key=d.depends_on
              WHERE d.version_id=? AND parent.status='SUCCEEDED'
              """,
              runId,
              run.get("version_id"))) {
        outputs
            .computeIfAbsent((String) edge.get("task_key"), k -> new TreeMap<>())
            .put(
                (String) edge.get("parent_key"), json.read((String) edge.get("output"), Map.class));
      }
      for (var task : ready)
        dispatch(run, task, outputs.getOrDefault(task.get("task_key"), Map.of()));
    }
    queue.recompute(runId);
  }

  private void dispatch(
      Map<String, Object> run, Map<String, Object> task, Map<String, Object> dependencies) {
    UUID id = (UUID) task.get("id");
    UUID attempt = UUID.randomUUID();
    int number = ((Number) task.get("attempt_count")).intValue() + 1;
    db.update(
        "INSERT INTO task_attempt(id,task_run_id,number,status,eligible_at)"
            + " VALUES(?,?,?,'DISPATCHED',?)",
        attempt,
        id,
        number,
        task.get("available_at"));
    lifecycle.move(id, TaskState.READY, TaskState.DISPATCHED);
    db.update(
        """
        UPDATE task_run SET current_attempt=?,attempt_count=?,lease_until=clock_timestamp()+interval '30 seconds',
        deadline=null,error=null WHERE id=?
        """,
        attempt,
        number,
        id);
    var payload =
        Map.of(
            "attemptId",
            attempt,
            "taskRunId",
            id,
            "runId",
            run.get("id"),
            "taskKey",
            task.get("task_key"),
            "type",
            task.get("type"),
            "attempt",
            number,
            "idempotencyKey",
            id.toString(),
            "input",
            json.read(run.get("input").toString(), Map.class),
            "dependencies",
            dependencies);
    db.update(
        "INSERT INTO outbox(topic,message_key,payload) VALUES(?,?,?::jsonb)",
        "dagrion.tasks." + task.get("type"),
        id.toString(),
        json.write(payload));
  }
}
