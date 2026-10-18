package io.dagrion;

import static io.dagrion.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

@Timeout(value = 120, unit = TimeUnit.SECONDS)
@org.junit.jupiter.api.parallel.Execution(org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD)
@Testcontainers
@SpringBootTest(
    properties = {
      "dagrion.scheduler=false",
      "dagrion.messaging=false",
      "dagrion.jwt-secret=integration-test-only-secret-32-chars-long",
      "dagrion.worker-secret=integration-test-only-worker-32-chars-long"
    })
class EngineIntegrationTest {
  @Container
  static PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>("postgres:16.10-alpine")
          .withStartupTimeout(java.time.Duration.ofMinutes(3));

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", postgres::getJdbcUrl);
    r.add("spring.datasource.username", postgres::getUsername);
    r.add("spring.datasource.password", postgres::getPassword);
  }

  @Autowired JdbcTemplate db;
  @Autowired Engine engine;
  @Autowired WorkflowService workflows;
  @Autowired WorkerController workers;
  UUID project, definition, version;

  TaskDefinition task(String key, String... deps) {
    return new TaskDefinition(key, "TestTask", List.of(deps), new RetryPolicy(3, 100, 2, 1000), 60);
  }

  @Autowired SchedulingService scheduling;
  @Autowired AttemptService attemptService;
  @Autowired TaskLifecycle lifecycle;
  @Autowired ResultConsumer results;

  UUID session(String worker) {
    return db.queryForObject("select session_id from worker where id=?", UUID.class, worker);
  }

  boolean claim(UUID attempt, String worker) {
    return engine.claim(attempt, worker, session(worker));
  }

  boolean renew(UUID attempt, String worker) {
    return engine.renew(attempt, worker, session(worker));
  }

  Result result(
      UUID attempt, String worker, boolean success, Map<String, Object> output, String error) {
    return new Result(attempt, worker, success, output, error, session(worker), true);
  }

  @BeforeEach
  void setup() {
    db.execute("truncate app_user cascade");
    db.execute("truncate worker cascade");
    db.execute("truncate outbox, rejected_result");
    UUID user = UUID.randomUUID();
    project = UUID.randomUUID();
    definition = UUID.randomUUID();
    db.update(
        "insert into app_user(id,email,password_hash) values(?,?,'test')",
        user,
        user + "@example.test");
    db.update("insert into project(id,owner_id,name) values(?,?,'test')", project, user);
    db.update(
        "insert into workflow_definition(id,project_id,name) values(?,?,'test')",
        definition,
        project);
    version =
        workflows.version(
            definition, new VersionRequest(List.of(task("a"), task("b"), task("c", "a", "b"))));
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                new Security.Identity(null, null, true), null, List.of()));
    workers.register(new WorkerRegistration("worker-1", List.of("TestTask")));
    workers.register(new WorkerRegistration("worker-2", List.of("TestTask")));
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  UUID start() {
    return workflows.start(
        project, UUID.randomUUID().toString(), new StartRequest(version, Map.of("order", 1)));
  }

  UUID attempt(UUID run, String key) {
    return db.queryForObject(
        "select current_attempt from task_run where run_id=? and task_key=?", UUID.class, run, key);
  }

  String state(UUID run, String key) {
    return db.queryForObject(
        "select status from task_run where run_id=? and task_key=?", String.class, run, key);
  }

  void success(UUID run, String key) {
    UUID a = attempt(run, key);
    assertTrue(claim(a, "worker-1"));
    assertTrue(engine.result(result(a, "worker-1", true, Map.of("ok", true), null)));
  }

  @Test
  void idempotencyAndPayloadConflict() {
    var req = new StartRequest(version, Map.of("a", 1));
    UUID first = workflows.start(project, "stable", req);
    assertEquals(first, workflows.start(project, "stable", req));
    assertEquals(1, db.queryForObject("select count(*) from workflow_run", Integer.class));
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> workflows.start(project, "stable", new StartRequest(version, Map.of("a", 2))));
  }

  @Test
  void concurrentIdempotencySerializesCreation() throws Exception {
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a =
          pool.submit(() -> workflows.start(project, "same", new StartRequest(version, Map.of())));
      var b =
          pool.submit(() -> workflows.start(project, "same", new StartRequest(version, Map.of())));
      assertEquals(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
    }
  }

  @Test
  void dependencyProgressionAndCompletion() {
    UUID run = start();
    engine.tick(run);
    assertEquals("DISPATCHED", state(run, "a"));
    assertEquals("DISPATCHED", state(run, "b"));
    assertEquals("PENDING", state(run, "c"));
    success(run, "a");
    engine.tick(run);
    assertEquals("PENDING", state(run, "c"));
    success(run, "b");
    engine.tick(run);
    success(run, "c");
    assertEquals(
        "SUCCEEDED",
        db.queryForObject("select status from workflow_run where id=?", String.class, run));
  }

  @Test
  void transactionalClaimHasSingleWinner() throws Exception {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    try (var pool = Executors.newFixedThreadPool(2)) {
      CountDownLatch gate = new CountDownLatch(1);
      var x =
          pool.submit(
              () -> {
                gate.await();
                return claim(a, "worker-1");
              });
      var y =
          pool.submit(
              () -> {
                gate.await();
                return claim(a, "worker-2");
              });
      gate.countDown();
      assertNotEquals(x.get(30, TimeUnit.SECONDS), y.get(30, TimeUnit.SECONDS));
    }
  }

  @Test
  void duplicateAndWrongWorkerResultsDoNotChangeState() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    assertTrue(claim(a, "worker-1"));
    assertFalse(engine.result(result(a, "worker-2", true, Map.of(), null)));
    var result = result(a, "worker-1", true, Map.of("value", 1), null);
    assertTrue(engine.result(result));
    assertFalse(engine.result(result));
    assertFalse(engine.result(result(a, "worker-1", false, Map.of(), "late")));
    assertEquals("SUCCEEDED", state(run, "a"));
  }

  @Test
  void workerHeartbeatAndLeaseRenewal() {
    db.update("update worker set last_heartbeat=now()-interval '1 minute' where id='worker-1'");
    workers.heartbeat("worker-1", new Session(session("worker-1")));
    assertTrue(
        db.queryForObject(
            "select last_heartbeat>now()-interval '5 seconds' from worker where id='worker-1'",
            Boolean.class));
    assertTrue(
        db.queryForObject(
            "select received_at>now()-interval '5 seconds' from worker_heartbeat where"
                + " worker_id='worker-1'",
            Boolean.class));
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    assertTrue(claim(a, "worker-1"));
    assertTrue(renew(a, "worker-1"));
    assertFalse(renew(a, "worker-2"));
  }

  @Test
  void workerCrashExpiresLeaseAndAnotherWorkerRecovers() {
    UUID run = start();
    engine.tick(run);
    UUID old = attempt(run, "a");
    assertTrue(claim(old, "worker-1"));
    db.update(
        "update task_run set lease_until=now()-interval '1 second' where current_attempt=?", old);
    assertFalse(renew(old, "worker-1"));
    engine.tick(run);
    assertEquals("RETRY_WAIT", state(run, "a"));
    db.update(
        "update task_run set available_at=now()-interval '1 second' where current_attempt=?", old);
    engine.tick(run);
    UUID next = attempt(run, "a");
    assertNotEquals(old, next);
    assertTrue(claim(next, "worker-2"));
    assertFalse(engine.result(result(old, "worker-1", true, Map.of(), null)));
    assertTrue(engine.result(result(next, "worker-2", true, Map.of(), null)));
    assertEquals("SUCCEEDED", state(run, "a"));
  }

  @Test
  void absoluteTimeoutCannotBeExtendedByHeartbeat() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    claim(a, "worker-1");
    db.update("update task_run set deadline=now()-interval '1 second' where current_attempt=?", a);
    assertFalse(renew(a, "worker-1"));
    engine.tick(run);
    assertEquals("RETRY_WAIT", state(run, "a"));
  }

  @Test
  void retriesExhaustToDeadLetterAndFailWorkflow() {
    UUID run = start();
    for (int i = 0; i < 3; i++) {
      engine.tick(run);
      UUID a = attempt(run, "a");
      assertTrue(claim(a, "worker-1"));
      assertTrue(engine.result(result(a, "worker-1", false, Map.of(), "transient")));
      db.update("update task_run set available_at=now()-interval '1 second' where run_id=?", run);
    }
    assertEquals("DEAD_LETTERED", state(run, "a"));
    assertEquals("CANCELLED", state(run, "c"));
    assertEquals(
        "FAILED",
        db.queryForObject("select status from workflow_run where id=?", String.class, run));
  }

  @Test
  void cancellationFencesLateResultsAndClaims() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a"), b = attempt(run, "b");
    claim(a, "worker-1");
    engine.cancel(run);
    assertFalse(engine.result(result(a, "worker-1", true, Map.of(), null)));
    assertFalse(claim(b, "worker-2"));
    engine.tick(run);
    assertEquals(
        3,
        db.queryForObject(
            "select count(*) from task_run where run_id=? and status='CANCELLED'",
            Integer.class,
            run));
  }

  @Test
  void schedulerReentryDoesNotRedispatch() {
    UUID run = start();
    engine.tick(run);
    engine.tick(run);
    assertEquals(2, db.queryForObject("select count(*) from task_attempt", Integer.class));
    assertEquals(
        2,
        db.queryForObject(
            "select count(*) from outbox where payload->>'runId'=?",
            Integer.class,
            run.toString()));
  }

  @Test
  void newEngineInstanceResumesDurableState() {
    UUID run = start();
    engine.tick(run);
    success(run, "a");
    Engine restarted = new Engine(db, scheduling, attemptService, lifecycle);
    restarted.tick(run);
    assertEquals("SUCCEEDED", state(run, "a"));
    assertEquals("PENDING", state(run, "c"));
    success(run, "b");
    restarted.tick(run);
    assertEquals("DISPATCHED", state(run, "c"));
  }

  @Test
  void fourSchedulersRaceAcrossManyWorkflowsWithoutDuplicateAttempts() throws Exception {
    List<UUID> runs = new ArrayList<>();
    for (int i = 0; i < 32; i++) runs.add(start());
    try (var pool = Executors.newFixedThreadPool(4)) {
      CountDownLatch gate = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();
      for (int i = 0; i < 4; i++)
        futures.add(
            pool.submit(
                () -> {
                  gate.await();
                  for (int n = 0; n < 100; n++) engine.tickNext();
                  return null;
                }));
      gate.countDown();
      for (var f : futures) f.get(30, TimeUnit.SECONDS);
    }
    assertEquals(64, db.queryForObject("select count(*) from task_attempt", Integer.class));
    assertEquals(
        0,
        db.queryForObject(
            "select count(*) from (select task_run_id from task_attempt group by task_run_id having"
                + " count(*)>1) x",
            Integer.class));
    for (UUID run : runs) {
      assertEquals("DISPATCHED", state(run, "a"));
      assertEquals("PENDING", state(run, "c"));
    }
  }

  @Test
  void twoSchedulerObjectsCompeteOnSameDueQueue() throws Exception {
    UUID run = start();
    Scheduler first =
        new Scheduler(
            engine,
            db,
            new ScheduleService(
                db, workflows, new Json(new com.fasterxml.jackson.databind.ObjectMapper())));
    Scheduler second =
        new Scheduler(
            engine,
            db,
            new ScheduleService(
                db, workflows, new Json(new com.fasterxml.jackson.databind.ObjectMapper())));
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a = pool.submit(first::tick);
      var b = pool.submit(second::tick);
      a.get(30, TimeUnit.SECONDS);
      b.get(30, TimeUnit.SECONDS);
    }
    assertEquals(2, db.queryForObject("select count(*) from task_attempt", Integer.class));
  }

  @Test
  void idleWorkflowsDoNotRemainImmediatelyDue() {
    UUID run = start();
    assertTrue(engine.tickNext());
    assertFalse(engine.tickNext());
    assertTrue(
        db.queryForObject(
            "select due_at>clock_timestamp() from schedule_queue where run_id=?",
            Boolean.class,
            run));
  }

  @Test
  void unclaimedDispatchDoesNotSpendExecutionBudget() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    for (int n = 0; n < 8; n++) {
      db.update(
          "update task_run set lease_until=clock_timestamp()-interval '1 second' where"
              + " current_attempt=?",
          a);
      engine.tick(run);
      assertEquals(a, attempt(run, "a"));
      assertEquals("DISPATCHED", state(run, "a"));
    }
    assertEquals(
        0,
        db.queryForObject(
            "select execution_count from task_run where current_attempt=?", Integer.class, a));
    assertTrue(claim(a, "worker-1"));
  }

  @Test
  void workflowDeadlineCancelsEvenNeverClaimedWork() {
    UUID run = start();
    engine.tick(run);
    db.update(
        "update workflow_run set deadline=clock_timestamp()-interval '1 second' where id=?", run);
    engine.tick(run);
    assertEquals(
        "FAILED",
        db.queryForObject("select status from workflow_run where id=?", String.class, run));
    assertEquals("CANCELLED", state(run, "a"));
  }

  @Test
  void scheduledStartWaitsUntilDue() {
    UUID run =
        workflows.start(
            project,
            "future",
            new StartRequest(version, Map.of(), java.time.Instant.now().plusSeconds(3600), 300, 2));
    engine.tick(run);
    assertEquals("PENDING", state(run, "a"));
    assertFalse(engine.tickNext());
  }

  @Test
  void priorityAndConcurrencyLimitControlDispatch() {
    var retry = new RetryPolicy(3, 100, 2, 1000);
    UUID v =
        workflows.version(
            definition,
            new VersionRequest(
                List.of(
                    new TaskDefinition("low", "TestTask", List.of(), retry, 60, -5, 0),
                    new TaskDefinition("high", "TestTask", List.of(), retry, 60, 10, 0))));
    UUID run = workflows.start(project, "priority", new StartRequest(v, Map.of(), null, 300, 1));
    engine.tick(run);
    assertEquals("DISPATCHED", state(run, "high"));
    assertEquals("READY", state(run, "low"));
    success(run, "high");
    engine.tick(run);
    assertEquals("DISPATCHED", state(run, "low"));
  }

  @Test
  void delayedTaskWaitsAfterDependenciesBecomeReady() {
    UUID v =
        workflows.version(
            definition,
            new VersionRequest(
                List.of(
                    new TaskDefinition(
                        "slow",
                        "TestTask",
                        List.of(),
                        new RetryPolicy(3, 100, 2, 1000),
                        60,
                        0,
                        60000))));
    UUID run = workflows.start(project, "delay", new StartRequest(v, Map.of()));
    engine.tick(run);
    assertEquals("READY", state(run, "slow"));
    assertNull(attempt(run, "slow"));
    db.update(
        "update task_run set available_at=clock_timestamp()-interval '1 second' where run_id=?",
        run);
    engine.tick(run);
    assertEquals("DISPATCHED", state(run, "slow"));
  }

  @Test
  void nonRetryableFailureDeadLettersImmediately() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    claim(a, "worker-1");
    engine.result(
        new Result(a, "worker-1", false, Map.of(), "invalid input", session("worker-1"), false));
    assertEquals("DEAD_LETTERED", state(run, "a"));
  }

  @Test
  void workerIdCannotBeStolenWhileLive() {
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> workers.register(new WorkerRegistration("worker-1", List.of("TestTask"))));
  }

  @Test
  void oldWorkerSessionCannotRenewOrCompleteNewOwnership() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    UUID old = session("worker-1");
    claim(a, "worker-1");
    db.update("update worker set status='OFFLINE' where id='worker-1'");
    workers.register(new WorkerRegistration("worker-1", List.of("TestTask")));
    assertFalse(engine.renew(a, "worker-1", old));
    assertFalse(engine.result(new Result(a, "worker-1", true, Map.of(), null, old, true)));
  }

  @Test
  void resultReceiptIsNotBrokerAcknowledgement() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    claim(a, "worker-1");
    assertEquals(false, attemptService.receipt(a, "worker-1", session("worker-1")).get("terminal"));
    assertTrue(renew(a, "worker-1"));
    engine.result(result(a, "worker-1", true, Map.of(), null));
    assertEquals(true, attemptService.receipt(a, "worker-1", session("worker-1")).get("accepted"));
  }

  @Test
  void malformedKafkaResultIsDurablyQuarantinedOnce() {
    db.update("delete from rejected_result");
    var record =
        new org.apache.kafka.clients.consumer.ConsumerRecord<String, String>(
            "dagrion.results", 0, 42, "key", "{invalid");
    results.accept(record);
    results.accept(record);
    assertEquals(1, db.queryForObject("select count(*) from rejected_result", Integer.class));
  }

  @Test
  void duplicateKafkaResultsAreIdempotent() {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    claim(a, "worker-1");
    String payload =
        new Json(new com.fasterxml.jackson.databind.ObjectMapper())
            .write(result(a, "worker-1", true, Map.of("value", 1), null));
    results.accept(
        new org.apache.kafka.clients.consumer.ConsumerRecord<>(
            "dagrion.results", 0, 1, "key", payload));
    results.accept(
        new org.apache.kafka.clients.consumer.ConsumerRecord<>(
            "dagrion.results", 0, 2, "key", payload));
    assertEquals(
        1,
        db.queryForObject(
            "select count(*) from task_event where task_run_id=(select task_run_id from"
                + " task_attempt where id=?) and to_state='SUCCEEDED'",
            Integer.class,
            a));
  }

  @Test
  void cancellationAndCompletionRaceNeverResurrectsWorkflow() throws Exception {
    UUID run = start();
    engine.tick(run);
    UUID a = attempt(run, "a");
    claim(a, "worker-1");
    Result result = result(a, "worker-1", true, Map.of(), null);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var one = pool.submit(() -> engine.result(result));
      var two = pool.submit(() -> engine.cancel(run));
      one.get(30, TimeUnit.SECONDS);
      two.get(30, TimeUnit.SECONDS);
    }
    assertEquals(
        "CANCELLED",
        db.queryForObject("select status from workflow_run where id=?", String.class, run));
    assertFalse(engine.result(result));
  }

  @Test
  void manualReplayPreservesHistoryAndIsIdempotent() {
    UUID run = start();
    engine.cancel(run);
    UUID replay = workflows.replay(run, "replay-once");
    assertNotEquals(run, replay);
    assertEquals(replay, workflows.replay(run, "replay-once"));
    assertEquals(
        run,
        db.queryForObject("select parent_run_id from workflow_run where id=?", UUID.class, replay));
  }

  @Test
  void startKeyIncludesSchedulingOptions() {
    workflows.start(project, "options", new StartRequest(version, Map.of(), null, 300, 1));
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () ->
            workflows.start(project, "options", new StartRequest(version, Map.of(), null, 300, 2)));
  }

  @Test
  void fiftySiblingClaimsAndResultsRunConcurrentlyWithoutDuplicatingOwnership() throws Exception {
    List<TaskDefinition> tasks = new ArrayList<>();
    for (int i = 0; i < 50; i++) tasks.add(task("task" + i));
    UUID v = workflows.version(definition, new VersionRequest(tasks));
    UUID run = workflows.start(project, "wide", new StartRequest(v, Map.of(), null, 300, 100));
    engine.tick(run);
    List<UUID> ids =
        db.queryForList("select current_attempt from task_run where run_id=?", UUID.class, run);
    try (var pool = Executors.newFixedThreadPool(8)) {
      List<Future<Boolean>> futures = new ArrayList<>();
      for (UUID id : ids) futures.add(pool.submit(() -> claim(id, "worker-1")));
      for (var future : futures) assertTrue(future.get(60, TimeUnit.SECONDS));
      db.update(
          "UPDATE task_run SET lease_until=clock_timestamp()+interval '120 seconds',"
              + " deadline=clock_timestamp()+interval '120 seconds' WHERE run_id=?",
          run);
      futures.clear();
      UUID session = session("worker-1");
      for (UUID id : ids)
        futures.add(
            pool.submit(
                () ->
                    engine.result(
                        new Result(id, "worker-1", true, Map.of(), null, session, true))));
      for (var future : futures) assertTrue(future.get(60, TimeUnit.SECONDS));
    }
    assertEquals(
        "SUCCEEDED",
        db.queryForObject("select status from workflow_run where id=?", String.class, run));
    assertEquals(
        50,
        db.queryForObject(
            "select count(*) from task_attempt where status='SUCCEEDED'", Integer.class));
  }

  @Test
  void manualReplayCannotReturnTheFailedOriginalRunWhenItsKeyIsReused() {
    UUID run = workflows.start(project, "original-key", new StartRequest(version, Map.of()));
    engine.cancel(run);
    UUID replay = workflows.replay(run, "original-key");
    assertNotEquals(run, replay);
  }

  @Autowired ScheduleService scheduleService;

  @Test
  void concurrentScheduleFiresCreateOneOccurrenceAndCoalesceMissedIntervals() throws Exception {
    UUID schedule = UUID.randomUUID();
    db.update(
        "insert into"
            + " workflow_schedule(id,project_id,version_id,input,interval_seconds,next_fire_at)"
            + " values(?,?,?,'{}'::jsonb,10,clock_timestamp()-interval '1 hour')",
        schedule,
        project,
        version);
    try (var pool = Executors.newFixedThreadPool(2)) {
      CountDownLatch gate = new CountDownLatch(1);
      var a =
          pool.submit(
              () -> {
                gate.await();
                return scheduleService.fireNext();
              });
      var b =
          pool.submit(
              () -> {
                gate.await();
                return scheduleService.fireNext();
              });
      gate.countDown();
      assertNotEquals(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
    }
    assertEquals(1, db.queryForObject("select count(*) from workflow_run", Integer.class));
    assertTrue(
        db.queryForObject(
            "select next_fire_at>clock_timestamp() from workflow_schedule where id=?",
            Boolean.class,
            schedule));
  }
  @Autowired org.springframework.transaction.support.TransactionTemplate transaction;

  @Test
  void operationTimestampsRemainOrderedInsideAnOlderTransaction() {
    UUID run = start();
    transaction.executeWithoutResult(status -> {
      // Freeze now() before readiness is evaluated. This fails with the V1 dispatch default.
      db.queryForObject("select now()", java.sql.Timestamp.class);
      db.execute("select pg_sleep(0.05)");
      engine.tick(run);
      assertEquals(0, db.queryForObject(
          "select count(*) from task_attempt a join task_run t on t.id=a.task_run_id "
              + "where t.run_id=? and (a.dispatched_at<a.eligible_at or a.dispatched_at<t.ready_at)",
          Integer.class, run));
      assertEquals(2, db.queryForObject(
          "select count(*) from task_attempt a join task_run t on t.id=a.task_run_id where t.run_id=?",
          Integer.class, run));
    });
    success(run, "a");
    success(run, "b");
    engine.tick(run);
    success(run, "c");
    assertEquals(0, db.queryForObject(
        "select count(*) from task_attempt a join task_run t on t.id=a.task_run_id "
            + "where t.run_id=? and (a.started_at<a.dispatched_at or a.finished_at<a.started_at "
            + "or a.result_received_at<a.finished_at)", Integer.class, run));
    assertTrue(db.queryForObject(
        "select finished_at>=created_at from workflow_run where id=?", Boolean.class, run));
  }

  @Test
  void differentSubmissionKeysDoNotWaitForAnUncommittedSibling() throws Exception {
    CountDownLatch inserted = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(() -> transaction.execute(status -> {
        UUID run = workflows.start(project, "held", new StartRequest(version, Map.of()));
        inserted.countDown();
        try {
          if (!release.await(20, TimeUnit.SECONDS)) throw new AssertionError("Release timed out");
        } catch (InterruptedException error) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(error);
        }
        return run;
      }));
      try {
        assertTrue(inserted.await(10, TimeUnit.SECONDS));
        var second = pool.submit(() -> workflows.start(project, "independent", new StartRequest(version, Map.of())));
        assertNotNull(second.get(5, TimeUnit.SECONDS));
      } finally {
        release.countDown();
      }
      assertNotNull(first.get(10, TimeUnit.SECONDS));
    }
    assertEquals(2, db.queryForObject("select count(*) from workflow_run", Integer.class));
  }

  @Autowired MetricsService metrics;

  @Test
  void missingLatencySamplesAreNotReportedAsZero() {
    var observation = metrics.collect(project);
    assertNull(observation.get("scheduling_0.5"));
    assertEquals(0.0, observation.get("scheduling_samples").doubleValue());
  }

  @Test
  void historicalNegativeLatencyRemainsVisibleInMetrics() {
    UUID run = start();
    engine.tick(run);
    db.update("update task_attempt set dispatched_at=eligible_at-interval '1 second' "
        + "where task_run_id in (select id from task_run where run_id=?)", run);
    var observation = metrics.collect(project);
    assertEquals(2.0, observation.get("scheduling_negative_samples").doubleValue());
    assertTrue(observation.get("scheduling_0.5") < 0);
  }

}
