package io.dagrion;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public engine boundary retained from Pass 1; responsibilities live in focused services. */
@Service
public class Engine {
  private final JdbcTemplate db;
  private final SchedulingService scheduling;
  private final AttemptService attempts;
  private final TaskLifecycle lifecycle;

  public Engine(
      JdbcTemplate db,
      SchedulingService scheduling,
      AttemptService attempts,
      TaskLifecycle lifecycle) {
    this.db = db;
    this.scheduling = scheduling;
    this.attempts = attempts;
    this.lifecycle = lifecycle;
  }

  public void tick(UUID run) {
    scheduling.tick(run);
  }

  public boolean tickNext() {
    return scheduling.tickNext();
  }

  public boolean claim(UUID attempt, String worker, UUID session) {
    return attempts.claim(attempt, worker, session);
  }

  public boolean renew(UUID attempt, String worker, UUID session) {
    return attempts.renew(attempt, worker, session);
  }

  public boolean result(Model.Result result) {
    return attempts.result(result);
  }

  @Transactional
  public void cancel(UUID run) {
    String status =
        db.queryForObject(
            "SELECT status FROM workflow_run WHERE id=? FOR UPDATE", String.class, run);
    if (!"RUNNING".equals(status)) return;
    lifecycle.cancelTasks(run);
    lifecycle.terminal(run, "CANCELLED");
  }
}
