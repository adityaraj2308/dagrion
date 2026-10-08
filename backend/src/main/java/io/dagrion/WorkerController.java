package io.dagrion;

import jakarta.validation.Valid;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@io.swagger.v3.oas.annotations.security.SecurityRequirements({
  @io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "WorkerSecret")
})
@RestController
@RequestMapping("/api/internal/workers")
public class WorkerController {
  private final JdbcTemplate db;
  private final Access access;
  private final Engine engine;
  private final AttemptService attempts;
  private final Json json;

  public WorkerController(
      JdbcTemplate db, Access access, Engine engine, AttemptService attempts, Json json) {
    this.db = db;
    this.access = access;
    this.engine = engine;
    this.attempts = attempts;
    this.json = json;
  }

  @PostMapping("/register")
  @Transactional
  public Map<String, Object> register(@Valid @RequestBody Model.WorkerRegistration request) {
    access.worker();
    int changed =
        db.update(
            """
            INSERT INTO worker(id,supported_types,status,session_id) VALUES(?,?::jsonb,'ONLINE',?)
            ON CONFLICT(id) DO UPDATE SET supported_types=excluded.supported_types,status='ONLINE',
                session_id=excluded.session_id,last_heartbeat=clock_timestamp()
            WHERE worker.session_id=excluded.session_id OR worker.status='OFFLINE'
                OR worker.last_heartbeat<clock_timestamp()-interval '30 seconds'
            """,
            request.workerId(),
            json.write(request.supportedTypes()),
            request.sessionId());
    if (changed != 1)
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Worker ID already has a live session");
    db.update(
        "INSERT INTO worker_heartbeat(worker_id) VALUES(?) ON CONFLICT(worker_id) DO UPDATE SET"
            + " received_at=clock_timestamp()",
        request.workerId());
    return Map.of("sessionId", request.sessionId(), "leaseSeconds", 15, "protocolVersion", 2);
  }

  @PostMapping("/{worker}/heartbeat")
  @Transactional
  public void heartbeat(@PathVariable String worker, @Valid @RequestBody Model.Session session) {
    access.worker();
    if (db.update(
            "UPDATE worker SET last_heartbeat=clock_timestamp(),status='ONLINE' WHERE id=? AND"
                + " session_id=?",
            worker,
            session.sessionId())
        != 1) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Worker session fenced");
    }
    db.update(
        "INSERT INTO worker_heartbeat(worker_id) VALUES(?) ON CONFLICT(worker_id) DO UPDATE SET"
            + " received_at=clock_timestamp()",
        worker);
  }

  @PostMapping("/claim")
  public Object claim(@Valid @RequestBody Model.Claim claim) {
    access.worker();
    return Map.of("accepted", engine.claim(claim.attemptId(), claim.workerId(), claim.sessionId()));
  }

  @PostMapping("/renew")
  public Object renew(@Valid @RequestBody Model.Claim claim) {
    access.worker();
    return Map.of("accepted", engine.renew(claim.attemptId(), claim.workerId(), claim.sessionId()));
  }

  @PostMapping("/receipt")
  public Object receipt(@Valid @RequestBody Model.Claim claim) {
    access.worker();
    return attempts.receipt(claim.attemptId(), claim.workerId(), claim.sessionId());
  }

  @PostMapping("/{worker}/offline")
  public void offline(@PathVariable String worker, @Valid @RequestBody Model.Session session) {
    access.worker();
    db.update(
        "UPDATE worker SET status='OFFLINE' WHERE id=? AND session_id=?",
        worker,
        session.sessionId());
  }
}
