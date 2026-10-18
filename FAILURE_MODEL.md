# Failure model

## Ownership and process sessions

Every worker boot chooses a new UUID session and reuses it for registration retries. A live worker ID cannot be replaced by another session. Registration may replace an OFFLINE/30-second-stale worker; subsequent heartbeats, claims, renewals, and results require the matching session. Register distinct IDs for simultaneously running processes. Sessions fence old processes; the shared worker secret still defines a trusted fleet boundary, not tenant isolation.

Attempt identity is independent of the stable task-run idempotency key. A new execution attempt gets a new UUID. A late result from the previous attempt/session cannot mutate newer ownership. Registration and attempt operations coordinate using worker row locks, closing check-versus-rotation races.

## Leases and budgets

- Unclaimed dispatch lease: 30 seconds. Expiry retransmits the **same** attempt envelope and advances its lease. No application execution budget is consumed.
- Claimed execution lease: 15 seconds, maintained approximately every 3 seconds.
- Task deadline: immutable per claimed attempt; renewing never extends it.
- Workflow deadline: measured from scheduled start, independent of worker health. Default 3,600 seconds; explicit range 1–604,800.
- Offline: worker heartbeat older than 30 seconds, detected on a 5-second sweep. Recovery is driven by task leases, not fleet display status.

`attempt_count` records created attempt identities. `execution_count` increments only at successful claim and governs `maxAttempts`. An execution that crashes after claim consumes an execution attempt because its effects are uncertain. A never-claimed dispatch does not. Infrastructure can stay unavailable until the workflow deadline, preventing infinite immortal runs while avoiding accidental depletion of application retries.

## Result acknowledgment

Workers retain completed outputs in their active set, continue lease renewal and repeat Kafka result publication until `/receipt` reports a terminal database attempt. A broker producer acknowledgment is not a durable workflow completion acknowledgment. Publication retries are expected; consumer fencing makes them idempotent.

If backend/result consumption is delayed but the lease API remains available, workers continue holding ownership until the absolute task deadline. If the backend is unavailable long enough to prevent renewal, the lease expires and the effect may execute again. No acknowledgment design eliminates that external-effect ambiguity. If a worker dies with an unpublished/in-memory result, recovery repeats execution; stable provider idempotency is required.

## Failure windows

| Fault | Behavior |
|---|---|
| Start response lost | Same project/key/request retrieves committed run |
| Scheduler dies before commit | Due queue and prior state remain; another scheduler retries |
| Publisher sends then crashes before marking sent | Duplicate dispatch; claim has one winner |
| Worker absent before claim | Same attempt redispatched, execution count unchanged |
| Worker disappears after claim | Lease expiry records timeout; new fenced attempt after jittered backoff |
| Old worker returns after replacement | Wrong session/attempt rejected; current state unchanged |
| Worker charges payment then crashes | Charge may have happened; provider must deduplicate stable task-run key |
| Kafka result duplicated/reordered | Terminal/current-attempt checks prevent conflicting state changes |
| Malformed result | Hash/reason/source offset quarantined transactionally; partition continues |
| Database failure during result handling | Exception propagates; Kafka offset is not acknowledged; retry later |
| Backend restart | PostgreSQL state/outbox/queue and Kafka offsets resume |
| Task deadline despite heartbeat | Attempt times out; renewal cannot revive it |
| Non-retryable error | Immediate dead letter; workflow fails |
| All execution attempts exhausted | Dead letter; remaining nonterminal tasks cancelled |
| Cancellation races completion | Workflow lock orders them; terminal run cannot be resurrected |

## Cancellation and replay

Cancellation is logical. SDK handlers can call `checkLease` / `check_lease`; they cannot revoke an already submitted remote request. Python threads cannot be killed safely, and blocked/native handlers may require process isolation. Shutdown drains for a bounded period, then relies on leases. Container stop grace bounds an uncooperative process.

Manual retry creates a **new workflow**, preserving old attempts and recording `parent_run_id`. The new run has new task idempotency keys and re-executes successful predecessors; operators must understand this before replay. Replay keys are scoped by original run in a reserved namespace; they cannot accidentally return the failed original workflow. No selective unsafe resurrection of terminal tasks is exposed.

## Evidence

The integration suite races real transaction threads on PostgreSQL Testcontainers. The fault script injects actual Kafka messages and process failures. `VERIFICATION.md` distinguishes compiled tests from executed distributed scenarios. Unit SDK tests cover pending receipts and rejected leases with controlled transports; those are not Kafka integration tests.


## Completion event time

An accepted result records one DB event timestamp `GREATEST(clock_timestamp(), started_at)`
in both attempt `finished_at` and `result_received_at`. This bounds completion by the accepted
claim even after a small VM clock regression; it does not relax attempt/session/lease/deadline
checks. Other task/workflow event clocks are not guaranteed globally monotonic. Benchmark
ordering checks remain active, and historical invalid samples are not rewritten or suppressed.

The owner-verified final intermediate matrix completed all 10,000 tasks in each worker-count
cell with zero workflow failures and zero invalid attempt ordering. That evidence does not
replace fault-injection testing or prove that external effects executed exactly once.

## Account and administration failures

Email delivery and database commit are not atomic. The delivery adapter sanitizes failures; a
link sent before a failed commit may be invalid, so request a fresh link. Repeated reset requests
replace the previous token. Successful reset/change invalidates all application sessions.
OAuth provider failures return to the login screen without creating a session. Missing provider
credentials do not block core application startup.

Resource deletion refuses active runs and rolls back on any database error. It never silently
abandons associated tasks. Archive hides a project and blocks new work, but already-active runs
continue. Broker records and external effects survive database deletion according to their own
retention/ownership model. Cancellation remains cooperative at the worker boundary.
