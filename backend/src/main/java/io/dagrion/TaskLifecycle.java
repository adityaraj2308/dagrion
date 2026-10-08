package io.dagrion;

import static io.dagrion.Model.RetryPolicy;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Mutations run inside a caller transaction that owns the workflow's exclusive lock. */
@Component
public class TaskLifecycle {
  private final JdbcTemplate db;

  public TaskLifecycle(JdbcTemplate db) {
    this.db = db;
  }

  public void move(UUID id, TaskState from, TaskState to) {
    from.require(to);
    int changed =
        db.update(
            "UPDATE task_run SET status=? WHERE id=? AND status=?", to.name(), id, from.name());
    if (changed != 1) throw new IllegalStateException("Concurrent or invalid task transition");
    db.update(
        "INSERT INTO task_event(task_run_id,from_state,to_state) VALUES(?,?,?)",
        id,
        from.name(),
        to.name());
  }

  public void retry(Map<String, Object> task, TaskState from, String error, boolean retryable) {
    UUID id = (UUID) task.get("id");
    int used = ((Number) task.get("execution_count")).intValue();
    int max = ((Number) task.get("max_attempts")).intValue();
    db.update("UPDATE task_run SET error=?,lease_until=null,deadline=null WHERE id=?", error, id);
    if (!retryable || used >= max) {
      move(id, from, TaskState.DEAD_LETTERED);
      db.update("UPDATE task_run SET finished_at=clock_timestamp() WHERE id=?", id);
      return;
    }
    RetryPolicy policy =
        new RetryPolicy(
            max,
            ((Number) task.get("initial_delay_ms")).longValue(),
            ((Number) task.get("multiplier")).doubleValue(),
            ((Number) task.get("max_delay_ms")).longValue(),
            ((Number) task.get("jitter")).doubleValue());
    long delay = policy.delay(used, ThreadLocalRandom.current().nextDouble());
    move(id, from, TaskState.RETRY_WAIT);
    db.update(
        "UPDATE task_run SET available_at=clock_timestamp()+(? * interval '1 millisecond') WHERE"
            + " id=?",
        delay,
        id);
  }

  public void cancelTasks(UUID run) {
    for (var task :
        db.queryForList("SELECT id,current_attempt,status FROM task_run WHERE run_id=?", run)) {
      TaskState state = TaskState.valueOf((String) task.get("status"));
      if (state.terminal()) continue;
      move((UUID) task.get("id"), state, TaskState.CANCELLED);
      db.update(
          "UPDATE task_run SET finished_at=clock_timestamp(),lease_until=null,deadline=null WHERE"
              + " id=?",
          task.get("id"));
      db.update(
          """
          UPDATE task_attempt SET status='CANCELLED',finished_at=clock_timestamp()
          WHERE id=? AND status IN ('DISPATCHED','RUNNING')
          """,
          task.get("current_attempt"));
    }
  }

  public void finish(UUID run) {
    List<String> states =
        db.queryForList("SELECT status FROM task_run WHERE run_id=?", String.class, run);
    if (states.contains("DEAD_LETTERED")) {
      cancelTasks(run);
      terminal(run, "FAILED");
    } else if (states.stream().allMatch("SUCCEEDED"::equals)) {
      terminal(run, "SUCCEEDED");
    }
  }

  public void terminal(UUID run, String status) {
    db.update(
        "UPDATE workflow_run SET status=?,finished_at=clock_timestamp() WHERE id=?", status, run);
    db.update("DELETE FROM schedule_queue WHERE run_id=?", run);
  }
}
