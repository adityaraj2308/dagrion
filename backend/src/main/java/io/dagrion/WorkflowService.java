package io.dagrion;

import static io.dagrion.Model.*;

import java.sql.Timestamp;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkflowService {
  private final JdbcTemplate db;
  private final Json json;
  private final WorkQueue queue;
  private final SubmissionLimits limits;

  public WorkflowService(JdbcTemplate db, Json json, WorkQueue queue, SubmissionLimits limits) {
    this.db = db;
    this.json = json;
    this.queue = queue;
    this.limits = limits;
  }

  @Transactional
  public UUID version(UUID definition, VersionRequest request) {
    limits.version(request);
    Dag.validate(request.tasks());

    db.queryForObject(
        "SELECT id FROM workflow_definition WHERE id=? FOR UPDATE",
        UUID.class,
        definition);

    int number =
        db.queryForObject(
            "UPDATE workflow_definition SET last_version=greatest(last_version, (SELECT coalesce(max(version),0) FROM workflow_version WHERE definition_id=workflow_definition.id))+1 WHERE id=? RETURNING last_version",
            Integer.class,
            definition);

    UUID id = UUID.randomUUID();

    db.update(
        "INSERT INTO workflow_version(id,definition_id,version) VALUES(?,?,?)",
        id,
        definition,
        number);

    for (var task : request.tasks()) {
      db.update(
          """
          INSERT INTO task_definition(
              version_id,
              task_key,
              type,
              max_attempts,
              initial_delay_ms,
              multiplier,
              max_delay_ms,
              timeout_seconds,
              priority,
              delay_ms,
              jitter
          )
          VALUES(?,?,?,?,?,?,?,?,?,?,?)
          """,
          id,
          task.key(),
          task.type(),
          task.retry().maxAttempts(),
          task.retry().initialDelay(),
          task.retry().multiplier(),
          task.retry().maxDelay(),
          task.timeoutSeconds(),
          task.priority(),
          task.delayMs(),
          task.retry().jitterFraction());
    }

    for (var task : request.tasks()) {
      for (String dependency : task.dependsOn()) {
        db.update(
            "INSERT INTO dependency VALUES(?,?,?)",
            id,
            task.key(),
            dependency);
      }
    }

    return id;
  }

  @Transactional
  public UUID start(UUID project, String key, StartRequest request) {
    limits.start(request);
    if (key == null || !key.matches("[\\x21-\\x7E]{1,200}")) {
      throw new IllegalArgumentException(
          "Idempotency-Key must be 1-200 visible ASCII characters");
    }

    String input = json.write(request.input());

    if (input.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65536) {
      throw new IllegalArgumentException("Input exceeds 64 KiB");
    }

    // Serialize only competing submissions for the same project/key. The lock is
    // transaction-scoped (also for replay/schedules); hash collisions only serialize
    // unrelated requests. Keep the unique constraint and hash check as durable guards.
    db.queryForList(
        "SELECT pg_advisory_xact_lock(hashtextextended(?,0))",
        project + ":" + key);

    String base = request.versionId() + ":" + input;

    // Default requests retain the V1 digest, preserving existing idempotency records.
    String hash =
        Json.hash(
            request.scheduledAt() == null
                    && request.timeoutSeconds() == null
                    && request.maxConcurrency() == null
                ? base
                : base
                    + ":"
                    + request.scheduledAt()
                    + ":"
                    + request.timeout()
                    + ":"
                    + request.concurrency());

    var existing =
        db.queryForList(
            "SELECT run_id,request_hash FROM idempotency_key WHERE project_id=? AND key=?",
            project,
            key);

    if (!existing.isEmpty()) {
      if (!existing.getFirst().get("request_hash").equals(hash)) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "Idempotency key reused with different request");
      }

      return (UUID) existing.getFirst().get("run_id");
    }

    int count =
        db.queryForObject(
            """
            SELECT count(*)
            FROM workflow_version v
            JOIN workflow_definition d ON d.id=v.definition_id
            WHERE v.id=? AND d.project_id=?
            """,
            Integer.class,
            request.versionId(),
            project);

    if (count != 1) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    UUID id = UUID.randomUUID();

    Timestamp scheduled =
        request.scheduledAt() == null
            ? db.queryForObject(
                "SELECT clock_timestamp()",
                Timestamp.class)
            : Timestamp.from(request.scheduledAt());

    Timestamp deadline =
        Timestamp.from(
            scheduled.toInstant().plusSeconds(request.timeout()));

    db.update(
        """
        INSERT INTO workflow_run(
            id,
            project_id,
            version_id,
            status,
            input,
            scheduled_at,
            deadline,
            max_concurrency,
            timeout_seconds
        )
        VALUES(?,?,?,'RUNNING',CAST(? AS jsonb),?,?,?,?)
        """,
        id,
        project,
        request.versionId(),
        input,
        scheduled,
        deadline,
        request.concurrency(),
        request.timeout());

    db.update(
        """
        INSERT INTO idempotency_key(
            project_id,
            key,
            request_hash,
            run_id
        )
        VALUES(?,?,?,?)
        """,
        project,
        key,
        hash,
        id);

    db.update(
        """
        INSERT INTO task_run(
            id,
            run_id,
            task_key,
            status
        )
        SELECT
            gen_random_uuid(),
            ?,
            task_key,
            'PENDING'
        FROM task_definition
        WHERE version_id=?
        """,
        id,
        request.versionId());

    db.update(
        "INSERT INTO schedule_queue(run_id,due_at) VALUES(?,?)",
        id,
        scheduled);

    return id;
  }

  /** Replay is a new run: terminal attempts and successful external effects are never erased. */
  @Transactional
  public UUID replay(UUID run, String key) {
    if (key == null || !key.matches("[\\x21-\\x7E]{1,200}")) {
      throw new IllegalArgumentException("Invalid replay key");
    }

    var old =
        db.queryForMap(
            "SELECT * FROM workflow_run WHERE id=?",
            run);

    if (!List.of("FAILED", "CANCELLED").contains(old.get("status"))) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Only failed or cancelled workflows can be replayed");
    }

    UUID next =
        start(
            (UUID) old.get("project_id"),
            "replay:" + Json.hash(run + ":" + key),
            new StartRequest(
                (UUID) old.get("version_id"),
                json.read(old.get("input").toString(), Map.class)));

    db.update(
        "UPDATE workflow_run SET parent_run_id=? WHERE id=?",
        run,
        next);

    return next;
  }
}
