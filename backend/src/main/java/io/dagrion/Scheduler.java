package io.dagrion;

import org.slf4j.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "dagrion.scheduler", havingValue = "true")
public class Scheduler {
  private final Engine engine;
  private final JdbcTemplate db;
  private final ScheduleService schedules;
  private static final Logger log = LoggerFactory.getLogger(Scheduler.class);

  public Scheduler(Engine engine, JdbcTemplate db, ScheduleService schedules) {
    this.engine = engine;
    this.db = db;
    this.schedules = schedules;
  }

  @Scheduled(fixedDelay = 200)
  public void tick() {
    try {
      for (int i = 0; i < 100 && engine.tickNext(); i++) {
        /* bounded due-work drain */
      }
      for (int i = 0; i < 20 && schedules.fireNext(); i++) {
        /* durable periodic starts */
      }
    } catch (RuntimeException error) {
      log.error(
          "Scheduler batch failed; transaction rolled back and durable work remains due", error);
    }
  }

  @Scheduled(fixedDelay = 5000)
  public void staleWorkers() {
    db.update(
        "UPDATE worker SET status='OFFLINE' WHERE last_heartbeat<clock_timestamp()-interval '30"
            + " seconds' AND status='ONLINE'");
  }
}
