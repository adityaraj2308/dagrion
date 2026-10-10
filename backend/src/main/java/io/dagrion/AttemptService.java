package io.dagrion;

import static io.dagrion.Model.Result;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AttemptService {
  private final JdbcTemplate db;
  private final Json json;
  private final TaskLifecycle lifecycle;
  private final WorkQueue queue;

  public AttemptService(JdbcTemplate db, Json json, TaskLifecycle lifecycle, WorkQueue queue) {
    this.db = db;
    this.json = json;
    this.lifecycle = lifecycle;
    this.queue = queue;
  }

  private UUID lockRun(UUID attempt, boolean exclusive) {
    var ids =
        db.queryForList(
            "SELECT t.run_id FROM task_attempt a JOIN task_run t ON t.id=a.task_run_id WHERE"
                + " a.id=?",
            UUID.class,
            attempt);

    if (ids.isEmpty()) return null;

    // Shared locks allow sibling claims/renewals, but conflict with cancellation and
    // scheduler/result updates.
    var rows =
        db.queryForList(
            "SELECT id FROM workflow_run WHERE id=? AND status='RUNNING' AND"
                + " deadline>clock_timestamp() FOR "
                + (exclusive ? "UPDATE" : "SHARE"),
            ids.getFirst());

    return rows.isEmpty() ? null : ids.getFirst();
  }

  private boolean session(String worker, UUID session) {
    if (session == null) return false;

    return !db.queryForList(
            "SELECT id FROM worker WHERE id=? AND session_id=? FOR SHARE", worker, session)
        .isEmpty();
  }

  @Transactional
  public boolean claim(UUID attempt, String worker, UUID session) {
    UUID run = lockRun(attempt, false);

    if (run == null || !session(worker, session)) return false;

    var tasks =
        db.queryForList(
            """
            SELECT t.*,d.type,d.timeout_seconds FROM task_run t
            JOIN workflow_run r ON r.id=t.run_id
            JOIN task_definition d ON d.version_id=r.version_id AND d.task_key=t.task_key
            WHERE t.current_attempt=? AND t.status='DISPATCHED'
              AND t.lease_until>clock_timestamp()
            FOR UPDATE OF t
            """,
            attempt);

    if (tasks.isEmpty()) return false;

    var task = tasks.getFirst();

    int supported =
        db.queryForObject(
            """
            SELECT count(*) FROM worker
            WHERE id=?
              AND session_id=?
              AND status='ONLINE'
              AND last_heartbeat>clock_timestamp()-interval '30 seconds'
              AND supported_types @> ?::jsonb
            """,
            Integer.class,
            worker,
            session,
            json.write(List.of(task.get("type"))));

    if (supported != 1) return false;

    lifecycle.move((UUID) task.get("id"), TaskState.DISPATCHED, TaskState.RUNNING);

    db.update(
        """
        UPDATE task_run
        SET execution_count=execution_count+1,
            lease_until=clock_timestamp()+interval '15 seconds',
            deadline=clock_timestamp()+(? * interval '1 second')
        WHERE id=?
        """,
        task.get("timeout_seconds"),
        task.get("id"));

    db.update(
        """
        UPDATE task_attempt
        SET worker_id=?,
            session_id=?,
            status='RUNNING',
            started_at=clock_timestamp()
        WHERE id=?
        """,
        worker,
        session,
        attempt);

    // Existing dispatch wake (30s) may be later than the new 15s lease or task deadline.
    db.update(
        """
        UPDATE schedule_queue
        SET due_at=least(
          due_at,
          (SELECT least(lease_until,deadline)
           FROM task_run
           WHERE current_attempt=?)
        )
        WHERE run_id=?
        """,
        attempt,
        run);

    return true;
  }

  @Transactional
  public boolean renew(UUID attempt, String worker, UUID session) {
    if (lockRun(attempt, false) == null || !session(worker, session)) return false;

    return db.update(
            """
            UPDATE task_run t
            SET lease_until=least(clock_timestamp()+interval '15 seconds',deadline)
            FROM task_attempt a
            WHERE t.id=a.task_run_id
              AND a.id=?
              AND a.worker_id=?
              AND a.session_id=?
              AND t.current_attempt=a.id
              AND t.status='RUNNING'
              AND t.lease_until>clock_timestamp()
              AND t.deadline>clock_timestamp()
            """,
            attempt,
            worker,
            session)
        == 1;
  }

  @Transactional
  public boolean result(Result result) {
    UUID run = lockRun(result.attemptId(), true);

    if (run == null || !session(result.workerId(), result.sessionId())) return false;

    var tasks =
        db.queryForList(
            """
            SELECT t.*,d.max_attempts,d.initial_delay_ms,d.multiplier,d.max_delay_ms,d.jitter
            FROM task_run t
            JOIN workflow_run r ON r.id=t.run_id
            JOIN task_definition d
              ON d.version_id=r.version_id
             AND d.task_key=t.task_key
            JOIN task_attempt a ON a.id=t.current_attempt
            WHERE a.id=?
              AND a.worker_id=?
              AND a.session_id=?
              AND t.status='RUNNING'
              AND t.lease_until>clock_timestamp()
              AND t.deadline>clock_timestamp()
            """,
            result.attemptId(),
            result.workerId(),
            result.sessionId());

    if (tasks.isEmpty()) return false;

    var task = tasks.getFirst();

    String output = json.write(result.output() == null ? Map.of() : result.output());

    if (output.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65536) {
      throw new IllegalArgumentException("Output exceeds 64 KiB");
    }

    String error =
        result.error() == null
            ? "Task failed"
            : result.error().substring(0, Math.min(4000, result.error().length()));

    /*
     * Preserve monotonic attempt timestamps.
     *
     * Docker Desktop / VM wall clocks can occasionally move backwards by a few
     * milliseconds. A completion timestamp must never precede started_at.
     *
     * Using one event timestamp for both finished_at and result_received_at also
     * prevents separate clock_timestamp() calls from being observed out of order.
     */
    db.update(
        """
        WITH event_time AS (
          SELECT GREATEST(clock_timestamp(), started_at) AS ts
          FROM task_attempt
          WHERE id=?
        )
        UPDATE task_attempt a
        SET status=?,
            output=?::jsonb,
            error=?,
            finished_at=e.ts,
            result_received_at=e.ts,
            failure_kind=?
        FROM event_time e
        WHERE a.id=?
        """,
        result.attemptId(),
        result.success() ? "SUCCEEDED" : "FAILED",
        output,
        result.success() ? null : error,
        result.success() ? null : (result.canRetry() ? "RETRYABLE" : "NON_RETRYABLE"),
        result.attemptId());

    UUID id = (UUID) task.get("id");

    if (result.success()) {
      lifecycle.move(id, TaskState.RUNNING, TaskState.SUCCEEDED);

      db.update(
          """
          UPDATE task_run
          SET output=?::jsonb,
              finished_at=clock_timestamp(),
              lease_until=null,
              deadline=null
          WHERE id=?
          """,
          output,
          id);
    } else {
      lifecycle.move(id, TaskState.RUNNING, TaskState.FAILED);
      lifecycle.retry(task, TaskState.FAILED, error, result.canRetry());
    }

    queue.wake(run);
    lifecycle.finish(run);

    return true;
  }

  public Map<String, Object> receipt(UUID attempt, String worker, UUID session) {
    var rows =
        db.queryForList(
            """
            SELECT status,result_received_at
            FROM task_attempt
            WHERE id=?
              AND worker_id=?
              AND session_id=?
            """,
            attempt,
            worker,
            session);

    if (rows.isEmpty()) {
      return Map.of(
          "terminal", true,
          "accepted", false,
          "status", "UNKNOWN");
    }

    var row = rows.getFirst();

    return Map.of(
        "terminal",
        !"RUNNING".equals(row.get("status")),
        "accepted",
        row.get("result_received_at") != null,
        "status",
        row.get("status"));
  }
}
