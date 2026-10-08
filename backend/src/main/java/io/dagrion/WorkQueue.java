package io.dagrion;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Calls that advance due_at hold the workflow lock. Renewal may only cause an early wake. */
@Component
public class WorkQueue {
  private final JdbcTemplate db;

  public WorkQueue(JdbcTemplate db) {
    this.db = db;
  }

  public void wake(UUID run) {
    db.update(
        """
        INSERT INTO schedule_queue(run_id,due_at) VALUES(?,clock_timestamp())
        ON CONFLICT(run_id) DO UPDATE SET due_at=least(schedule_queue.due_at,excluded.due_at)
        """,
        run);
  }

  public void recompute(UUID run) {
    db.update("DELETE FROM schedule_queue WHERE run_id=?", run);
    // READY tasks blocked by capacity wait for an active lease/result, not a busy poll.
    db.update(
        """
        INSERT INTO schedule_queue(run_id,due_at)
        SELECT r.id, greatest(r.scheduled_at, least(r.deadline,
            coalesce((SELECT min(CASE
                WHEN t.status IN ('DISPATCHED','RUNNING') THEN least(t.lease_until,t.deadline)
                WHEN t.status='RETRY_WAIT' THEN t.available_at
                WHEN t.status='READY' AND
                    (SELECT count(*) FROM task_run a WHERE a.run_id=r.id
                     AND a.status IN ('DISPATCHED','RUNNING')) < r.max_concurrency
                    THEN t.available_at
                END) FROM task_run t WHERE t.run_id=r.id),r.deadline)))
        FROM workflow_run r WHERE r.id=? AND r.status='RUNNING'
        """,
        run);
  }
}
