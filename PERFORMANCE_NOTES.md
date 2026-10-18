# Performance design notes and current evidence

The owner-verified local intermediate matrix now completes at 10.302969, 23.997044 and
58.937244 tasks/s for 1, 5 and 20 registered workers. See `BENCHMARKS.md` for completion,
latency and provenance. Those are worker-count comparisons, not isolated measurements of
each optimization. Source findings below are not a CPU profile or a measured query-plan claim.
This final polish environment cannot rerun PostgreSQL/Java/Docker verification.

## Root cause and timestamp audit

The scheduler starts a transaction, locks a workflow, and sets task readiness/availability
with `clock_timestamp()`. Dispatch then inserts an attempt without an explicit dispatch
clock. V1's default `now()` returns transaction start, before that readiness update. Thus
the original subtraction can be negative within a single database transaction; no host
clock skew or timezone conversion is necessary. PostgreSQL documents the distinction at
https://www.postgresql.org/docs/16/functions-datetime.html#FUNCTIONS-DATETIME-CURRENT.
V3 changes event defaults to `clock_timestamp()` without editing V1/V2 or repairing history.

| Timestamp | Source and interpretation after V3 |
|---|---|
| Workflow/task `created_at` | PostgreSQL actual insertion time; previously transaction start. |
| Workflow `scheduled_at` | DB current time for immediate starts, or user-supplied Java Instant for scheduled starts. May precede row creation. |
| Workflow `deadline` | Java Timestamp from scheduled instant plus duration. Existing CI fix retained. No local JVM current clock is used in this calculation. |
| Task `ready_at` | DB clock when scheduler recognizes readiness. Does not retrospectively measure when a dependency actually completed. |
| Task `available_at` / attempt `eligible_at` | DB clock plus delay/backoff; captured per attempt at dispatch. Retry eligibility can precede the subsequent scheduler visit. |
| Queue `due_at` | Scheduler wake bound (minimum relevant result/lease/retry/deadline). This is mutable scheduling state, not an event timestamp. |
| Attempt `dispatched_at` | DB clock at durable attempt insertion; not outbox send or Kafka receipt. |
| Task events/outbox creation | DB operation clocks instead of transaction-start defaults. |
| Outbox `sent_at` | DB clock after all batch broker acknowledgements, persisted when transaction commits. |
| Claim / attempt `started_at` | DB clock during accepted claim. Handler start is not separately stored. |
| Attempt `finished_at` / `result_received_at` | Accepted results use one `GREATEST(clock_timestamp(), started_at)` event timestamp for both. Timeout/cancellation use their own DB clocks. Receipt time is only populated for accepted results; neither field is worker-local handler completion time. |
| Task/workflow `finished_at` | DB clock in terminal transition, before transaction commit. |
| Worker registration/heartbeat | DB operation clock defaults and updates. |
| HTTP duration / benchmark elapsed | Python monotonic clock; never subtracted from DB wall clocks. |

All durable timestamps are `timestamptz`; JDBC Timestamp/Instant preserves the instant.
No timezone-to-local conversion or precision truncation participates in benchmark SQL.
`statement_timestamp()` remains the stable due-query bound for indexable range scans.
Metadata defaults unrelated to runtime events (user/project/definition/version/idempotency
creation) remain transaction timestamps. No handler-only execution duration is claimed.
The long-transaction regression forces `now()` to be older than readiness and checks dispatch,
claim and accepted-result order; the owner reports PostgreSQL integration verification after the final performance fix. Final polish adds separate metrics regressions that still need execution in CI.

## Hot-path changes and safety

1. **Claim lookup:** `AttemptService.claim` and its schedule wake query filter
   `task_run.current_attempt`; the FK had no supporting index. V3 adds one partial index.
   The old schema permits a full history scan per accepted claim. No EXPLAIN result is
   claimed. Existing `(run_id,task_key)` cannot directly serve this lookup. No broad
   `(run_id,status)` or redundant due/lease indexes were added.
2. **Project serialization:** every start previously held `project FOR UPDATE` through all
   inserts. A transaction-scoped PostgreSQL advisory lock now serializes only the same
   project/idempotency key. A stable DB hash is used, not a process-specific Java hash.
   Hash collisions only add serialization. The durable unique key, request-hash conflict
   check, FK validation and one transaction still guard creation. Same-key callers wait
   before querying the committed key. Replay/schedules share the same path. Existing
   same-key concurrency tests are retained; a new test holds one key uncommitted while
   another key commits in the same project. Deploy with old writers drained: mixed old/new
   locking protocols may produce unique-constraint errors, although duplicate runs roll back.
3. **Outbox:** old publisher waited per record for 20 acknowledgements, then slept 300ms.
   New publisher locks up to 100 rows with SKIP LOCKED, queues sends, awaits all acknowledgements
   with one 10s wait, and batches sent updates. Broker acks-all/idempotence and the DB transaction
   remain. Any send/ack/DB failure rolls back sent markers; messages acknowledged before failure
   can be delivered again. Existing fencing/idempotency handles this at-least-once window.
   Kafka `send` itself can still block on metadata/buffer limits; the 10s await is not a bound
   on the entire publisher transaction. New unit tests cover enqueue-before-wait and ack failure.
4. **Java worker completion:** results formerly waited for the 3s maintenance tick to publish,
   then a later tick to observe a receipt. Results now also publish immediately after handler
   execution; the unchanged maintenance path retries pending results and keeps renewing leases.
   Capacity is not released on Kafka acknowledgement. Receipt/session/stale-attempt checks are
   unchanged. Mock-producer tests cover immediate publication and retained state after send failure.
   Python workers retain their existing behavior; the matrix uses Java load workers.

The exclusive workflow locks for scheduler, results and cancellation and shared locks for
claims/renewals are unchanged. Dependency progression, timeouts, retry budgets, sessions,
stale-result rejection, cancellation and durable result receipts are unchanged. The prior
Kafka empty-partition lag fix and Java deadline fix are byte-preserved in their relevant logic.

## Query/index and configuration review

| Path | Existing support / remaining work |
|---|---|
| Due queue / schedules | `(due_at,run_id)` and enabled schedule due index; SKIP LOCKED on workflow rows. Queue recomputation deletes/reinserts once per scheduler visit and repeatedly counts active tasks for READY cases. |
| Unsent outbox / redispatch | Partial unsent-id index and `(message_key,id DESC)` already exist. Sent-history retention and payload writes still grow storage. |
| Tasks by workflow / completion | Unique `(run_id,task_key)` bounds reads to a workflow; active partial `(run_id,lease_until)` supports active scans. Completion reads all sibling states for every result; at 10 tasks modest, at wide workflows repeated work. |
| Attempts / receipts | Attempt UUID PK and unique `(task_run_id,number)` cover ownership/history. New `current_attempt` index covers reverse lookup. |
| Idempotency | Composite PK `(project_id,key)` already correct. Lock now aligns with the key. |
| Worker/session | Worker PK limits session reads to one row. Registration and heartbeat update worker plus worker_heartbeat (two writes); session shared locks can contend with heartbeat updates. No speculative extra index. |
| Dependencies | Composite dependency PK, task-definition PK and task-run unique key support set-based readiness. Parent outputs loaded once per workflow; repeated workflow JSON decode per dispatched task remains. |
| Rejected/stale results | Rejected-result topic/partition/offset PK deduplicates quarantine. Stale results use attempt/task PKs and existing fences; no new write/audit path. |
| Pools/executors | No explicit Hikari or Spring scheduler pool tuning in repo. A single scheduled drain does up to 100 workflow transactions, then 200ms delay; each dispatch has several SQL writes. Pool starvation needs runtime connection/wait evidence before resizing. |
| Kafka result consumption | One listener with no explicit concurrency; default consumer settings. Six result partitions exist, but no new concurrency tuning was applied without runtime measurement. |
| Worker consumption | `max.poll.records=1`, synchronous claim and commit per record; max 32 active entries per load worker. Per-worker maintenance sequentially polls receipts, renews and resends every 3s. Slow requests can still cause lease expiry. |
| Observability | Normal Compose omits the collector unless its profile is selected, but tracing defaults on. Benchmark-only override disables tracing on both Java services; normal observability remains. No measured overhead claim. |

## Remaining blockers and validation scope

The owner ran the 1,000-workflow matrix successfully; it has not been rerun in this final polish environment. Hardware/network/DB contention, six task partitions,
single result listener, sequential worker claim/commit and 3s receipt capacity retention remain
plausible bottlenecks. Their relative contribution and individual index/batching/key-lock
effects still require controlled profiling. Static removal of a scan/serial wait is not a throughput result.

The profiler is read-only apart from transaction-scoped row locks and does not enable extensions
or silently tune PostgreSQL. Capture in-load plans, pg_stat_activity and container statistics;
use representative backlog/history rather than empty end-of-run queues to choose further indexes.


## Final clock correction and presentation

After V3, a local VM clock regression still produced one accepted completion earlier than
its claim. The current `AttemptService.result()` creates a single causal event timestamp
bounded by `started_at`, and writes that exact value to finish and receipt. The final
20-worker rerun had zero invalid ordering. This invariant is preserved unchanged in the
product-polish patch. It does not provide a globally monotonic database clock or change
lease validity, and it is not a read-time clamp of latency measurements.

Dashboard metrics now return null for empty latency distributions (Prometheus NaN), preserve
negative historical observations, and expose sample/negative-sample counts in the project API.
Three stage aggregate queries replace nine percentile queries. This is a reporting correction,
not a newly benchmarked engine optimization. The benchmark harness and execution semantics
are unchanged in this final pass.

## Account/product pass

Session revocation now adds an indexed database lookup to each JWT request. API-key last-use
updates are coalesced to at most once per minute per key (concurrent boundary requests can both
update). Submission guards add a shared project lock to new run creation; archival/deletion take
an exclusive lock. Normal independent submissions remain compatible. No new throughput is claimed
for this candidate: rerun the existing matrix after functional gates, using the separate
verification worker artifact. Retention-heavy dashboard queries remain an optimization target.
