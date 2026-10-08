package io.dagrion;

import java.sql.Timestamp;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ScheduleService {
  private final JdbcTemplate db;
  private final WorkflowService workflows;
  private final Json json;

  public ScheduleService(JdbcTemplate db, WorkflowService workflows, Json json) {
    this.db = db;
    this.workflows = workflows;
    this.json = json;
  }

  @Transactional
  public boolean fireNext() {
    var rows =
        db.queryForList(
            """
            SELECT * FROM workflow_schedule WHERE enabled AND next_fire_at<=statement_timestamp()
            ORDER BY next_fire_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            """);
    if (rows.isEmpty()) return false;
    var schedule = rows.getFirst();
    workflows.start(
        (UUID) schedule.get("project_id"),
        "schedule:"
            + schedule.get("id")
            + ":"
            + ((Timestamp) schedule.get("next_fire_at")).toInstant(),
        new Model.StartRequest(
            (UUID) schedule.get("version_id"),
            json.read(schedule.get("input").toString(), Map.class),
            null,
            ((Number) schedule.get("timeout_seconds")).intValue(),
            ((Number) schedule.get("max_concurrency")).intValue()));
    // Coalesce missed intervals: never create an unbounded catch-up storm after an outage.
    db.update(
        "UPDATE workflow_schedule SET next_fire_at=clock_timestamp()+(interval_seconds * interval"
            + " '1 second') WHERE id=?",
        schedule.get("id"));
    return true;
  }
}
