package io.dagrion;

import io.micrometer.core.instrument.*;
import java.util.*;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Durable DB snapshots: gauges are not summed across backend replicas. No run/task IDs as labels.
 */
@Service
public class MetricsService {
  private final JdbcTemplate db;
  private volatile Map<String, Double> snapshot = Map.of();
  private static final Logger log = LoggerFactory.getLogger(MetricsService.class);

  public MetricsService(JdbcTemplate db, MeterRegistry registry) {
    this.db = db;
    for (String name :
        List.of(
            "workflows_started",
            "workflows_succeeded",
            "workflows_failed",
            "workflows_cancelled",
            "tasks_dispatched",
            "tasks_completed",
            "tasks_failed",
            "retries",
            "dead_letters",
            "active_workers",
            "lease_expirations",
            "due_workflows",
            "pending_outbox",
            "rejected_results")) {
      Gauge.builder("dagrion." + name, this, service -> service.snapshot.getOrDefault(name, 0.0))
          .register(registry);
    }
    for (String kind : List.of("scheduling", "queue", "execution")) {
      for (String quantile : List.of("0.5", "0.95", "0.99")) {
        String key = kind + "_" + quantile;
        Gauge.builder(
                "dagrion." + kind + ".latency.seconds",
                this,
                service -> {
                  Double value = service.snapshot.get(key);
                  return value == null ? Double.NaN : value;
                })
            .tag("quantile", quantile)
            .register(registry);
      }
    }
  }

  @Scheduled(fixedDelay = 30000, initialDelay = 10000)
  public void refresh() {
    try {
      snapshot = collect(null);
    } catch (RuntimeException error) {
      log.error("Metrics snapshot unavailable; retaining last observation", error);
    }
  }

  public Map<String, Double> collect(UUID project) {
    Map<String, Double> values = new LinkedHashMap<>();
    String filter = project == null ? "" : " WHERE project_id=?";
    Object[] args = project == null ? new Object[0] : new Object[] {project};
    var runs =
        db.queryForMap(
            "SELECT count(*) AS started,count(*) FILTER(WHERE status='SUCCEEDED') AS"
                + " succeeded,count(*) FILTER(WHERE status='FAILED') AS failed,count(*) FILTER(WHERE status='CANCELLED') AS cancelled FROM workflow_run"
                + filter,
            args);
    for (String name : List.of("started", "succeeded", "failed", "cancelled"))
      values.put("workflows_" + name, ((Number) runs.get(name)).doubleValue());
    String join =
        " FROM task_run t JOIN workflow_run r ON r.id=t.run_id"
            + (project == null ? "" : " WHERE r.project_id=?");
    var tasks =
        db.queryForMap(
            "SELECT coalesce(sum(greatest(execution_count-1,0)),0) AS retries,count(*) FILTER(WHERE"
                + " t.status='DEAD_LETTERED') AS dead_letters"
                + join,
            args);
    tasks.forEach((key, value) -> values.put(key, ((Number) value).doubleValue()));
    String attempts =
        " FROM task_attempt a JOIN task_run t ON t.id=a.task_run_id JOIN workflow_run r ON"
            + " r.id=t.run_id"
            + (project == null ? "" : " WHERE r.project_id=?");
    var counts =
        db.queryForMap(
            """
            SELECT count(*) AS tasks_dispatched,count(*) FILTER(WHERE a.status='SUCCEEDED') AS tasks_completed,
            count(*) FILTER(WHERE a.status='FAILED') AS tasks_failed,
            count(*) FILTER(WHERE a.status='TIMED_OUT') AS lease_expirations
            """
                + attempts,
            args);
    counts.forEach((key, value) -> values.put(key, ((Number) value).doubleValue()));
    Map<String, String> expressions =
        Map.of(
            "scheduling",
            "a.dispatched_at-a.eligible_at",
            "queue",
            "a.started_at-a.dispatched_at",
            "execution",
            "a.finished_at-a.started_at");
    for (var entry : expressions.entrySet()) {
      String seconds = "extract(epoch FROM " + entry.getValue() + ")";
      var latency = db.queryForMap(
          "SELECT count(" + seconds + ") AS samples,"
              + " count(*) FILTER(WHERE " + seconds + "<0) AS negative_samples,"
              + " percentile_cont(.5) WITHIN GROUP (ORDER BY " + seconds + ") AS p50,"
              + " percentile_cont(.95) WITHIN GROUP (ORDER BY " + seconds + ") AS p95,"
              + " percentile_cont(.99) WITHIN GROUP (ORDER BY " + seconds + ") AS p99"
              + attempts,
          args);
      values.put(entry.getKey() + "_samples", ((Number) latency.get("samples")).doubleValue());
      values.put(entry.getKey() + "_negative_samples", ((Number) latency.get("negative_samples")).doubleValue());
      for (var quantile : Map.of("0.5", "p50", "0.95", "p95", "0.99", "p99").entrySet()) {
        Number value = (Number) latency.get(quantile.getValue());
        // Unknown is not zero; historical clock anomalies must stay visible.
        values.put(entry.getKey() + "_" + quantile.getKey(), value == null ? null : value.doubleValue());
      }
    }

    if (project == null) {
      values.put(
          "active_workers",
          db.queryForObject(
              "SELECT count(*)::float8 FROM worker WHERE status='ONLINE' AND"
                  + " last_heartbeat>clock_timestamp()-interval '30 seconds'",
              Double.class));
      values.put(
          "due_workflows",
          db.queryForObject(
              "SELECT count(*)::float8 FROM schedule_queue WHERE due_at<=clock_timestamp()",
              Double.class));
      values.put(
          "pending_outbox",
          db.queryForObject(
              "SELECT count(*)::float8 FROM outbox WHERE sent_at IS NULL", Double.class));
      values.put(
          "rejected_results",
          db.queryForObject("SELECT count(*)::float8 FROM rejected_result", Double.class));
    }
    return values;
  }
}
