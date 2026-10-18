# Architecture and consistency model

Dagrion separates transaction responsibilities into `WorkflowService`, `SchedulingService`,
`AttemptService`, `TaskLifecycle`, `WorkQueue`, and `ScheduleService`; `Engine` is a small
facade. The API/messaging process and scheduler process share the backend image and database.
Workers use the same claim/renew/receipt protocol in Java and Python.

| Component | Authority |
|---|---|
| PostgreSQL | Definitions, runs, tasks, attempts, ownership, due times, outbox and quarantine |
| Scheduler | Computes eligibility and recovery while owning one workflow transaction |
| Kafka | Durable transport; does not grant execution ownership |
| Worker | Executes a handler only after a database-authorized claim |
| Result consumer | Commits an accepted outcome before acknowledging its Kafka record |

## Transaction boundaries

| Transaction | Atomic durable changes |
|---|---|
| Start | Run, tasks, submission key and initial due entry |
| Scheduler | Attempt, task state, outbox and next due time |
| Claim | Session check, task ownership and lease |
| Accepted result | Attempt outcome, task state, wakeup or workflow completion |


These are independent atomic boundaries. There is no transaction spanning PostgreSQL,
Kafka and arbitrary handler effects. A committed outbox row bridges transport failures;
leases recover abandoned claimed work. See [delivery semantics](DELIVERY_SEMANTICS.md).

## Durable queue and wakeups

Creation writes the run, tasks, start key and initial due entry in one transaction. A future start's entry is dated to `scheduled_at`. A result wakes its workflow in its result transaction. Claim moves the queued wake earlier if the execution lease/deadline precedes the dispatch lease. Renewal may leave an early wake in place; that causes one harmless check and recomputation rather than a missed expiry.

The scheduler selects one due queue entry joined to its workflow, locking only the workflow row with `SKIP LOCKED`. In that transaction it:

1. Checks the workflow deadline.
2. Redispatches expired unclaimed attempts without incrementing execution use; expires abandoned RUNNING attempts and chooses retry/dead letter.
3. Promotes all dependency-satisfied PENDING tasks and due RETRY_WAIT tasks using a single update/CTE, recording transition events.
4. Counts DISPATCHED + RUNNING tasks against the workflow limit.
5. Selects eligible READY tasks ordered by priority, due time, key; constructs dispatch/outbox records.
6. Recomputes the next due queue time from capacity-eligible READY tasks, retries, active leases/deadlines, and the workflow deadline.

READY tasks blocked by capacity wait for an active task's lease/result; they do not busy-loop. Default workflow deadline is one hour, configurable through seven days. A scheduler that dies mid-transaction releases its lock and rolls back; committed due work remains on disk. No in-memory scheduler lease is required while the database transaction owns the work.

## Lock ordering and isolation

All transactions use PostgreSQL READ COMMITTED. State-changing paths obey workflow → worker (when needed) → task ordering. Worker registration/heartbeat touch only worker rows. Result processing and cancellation acquire an exclusive workflow lock. Scheduling takes the same exclusive lock but skips contention. Claims and renewals acquire a shared workflow lock, then a shared current-session worker lock, then mutate a task row. This permits sibling claims/renewals while still conflicting with cancellation and workflow closure.

The shared lock is deliberately `FOR SHARE`, not merely `FOR KEY SHARE`: ordinary workflow status updates must conflict. A conditional task update and an exclusive task row lock make two claims of the same attempt have one winner. Exclusive workflow locks serialize result fan-in, retries and dispatch-capacity accounting. A long/wide workflow can still bottleneck on results; benchmarks expose this boundary rather than claiming it is eliminated.

Workflow start acquires a transaction-scoped advisory lock on a database hash of
`project UUID + idempotency key`, then checks the durable unique key and request digest.
Different keys in the same project can commit independently. Hash collisions cause extra
serialization, not incorrect deduplication. Version creation locks a definition. A periodic
schedule locks its due schedule row with `SKIP LOCKED` before calling the same start path.
Drain old writers on locking-model upgrades; old/new lock protocols are not a rolling-update contract.

## Database model

V1 remains the core schema. V2 adds process session IDs, execution budget counters, task delay/priority/jitter, workflow start/deadline/concurrency/lineage, durable due queue, fixed-interval schedules, result quarantine, and attempt timing metadata. Indexes support due-queue ordering, active task lookup, last dispatch envelope, key/project lookup and timing/event queries. V3 adds an index on non-null `current_attempt`
and changes runtime event defaults from transaction-start timestamps to operation clocks.

Run creation uses a set-based task insert. Eligibility and dependency reads are batched. Attempt/outbox/event writes remain proportional to actual work: each dispatch must persist its identity and payload. `TaskLifecycle.move` guards transitions and writes the journal. The set-based promotion explicitly restricts sources to PENDING/RETRY_WAIT and destination READY, the same legal transitions. No public API accepts arbitrary task state changes.

## State transitions

| From | Allowed next |
|---|---|
| PENDING | READY, CANCELLED |
| READY | DISPATCHED, CANCELLED |
| DISPATCHED | RUNNING, TIMED_OUT, CANCELLED |
| RUNNING | SUCCEEDED, FAILED, TIMED_OUT, CANCELLED |
| FAILED / TIMED_OUT | RETRY_WAIT, DEAD_LETTERED, CANCELLED |
| RETRY_WAIT | READY, CANCELLED |
| SUCCEEDED / CANCELLED / DEAD_LETTERED | none |

Unclaimed redispatch renews a dispatch lease and reuses the same attempt without a state transition. Claimed timeouts become TIMED_OUT then RETRY_WAIT/DEAD_LETTERED. A non-retryable failure dead-letters immediately. A dead letter fails the workflow and cancels remaining nonterminal work. Workflow deadline failure cancels unfinished tasks with a timeout reason; the run status is FAILED rather than introducing an incompatible new status.

## Remaining edges

SKIP LOCKED can temporarily defer a heavily contended workflow; leases/deadlines remain durable. PostgreSQL time governs ownership. Due discovery uses `statement_timestamp()`; event/lease operations use `clock_timestamp()`. Accepted attempt completion uses one timestamp bounded below by `started_at`, shared by `finished_at` and `result_received_at`; this preserves causal order if the VM wall clock regresses. It is not a globally monotonic clock for every state field. No fairness bound is promised. Scheduled intervals coalesce after downtime, so cadence drifts; no catch-up storm is generated. A workflow's locks do not fence external systems. Replica failover, multi-region control planes, durable DB backup/restore and per-tenant execution pools remain deployment concerns.


## Performance and operational boundaries

Each scheduler tick drains at most 100 due workflow transactions, then waits 200ms; scheduled
starts have a separate bounded drain. Dispatch still persists per-task attempt/event/outbox
writes. Result fan-in and cancellation serialize per workflow. The publisher locks up to
100 unsent rows, sends before awaiting all broker acknowledgements, and batches sent markers.
Claims benefit from V3's reverse attempt index; lookup by a foreign key does not create that
index automatically. Worker claim/commit and receipt/lease maintenance remain sequential paths.

The current local matrix is 10.30 / 24.00 / 58.94 tasks/s at 1 / 5 / 20 registered workers.
That is a worker-count comparison, not a controlled code-version speedup. Six task partitions,
DB work and coordination constrain scaling. See [benchmarks](BENCHMARKS.md) and
[performance notes](PERFORMANCE_NOTES.md); profiling is required before assigning causal shares.

## Account and resource consistency boundaries

V4 adds database-backed sessions, hashed account tokens, provider identities and resource archive
metadata. Account operations lock the user row before consuming tokens or revoking sessions.
A JWT is valid only while its unexpired session row exists. OAuth uses an isolated browser state
session; the application session is created through a short-lived one-time handoff.

Project ownership is resolved through definition/version/run/task ancestry. Project API keys
cannot administer accounts or owner-only key/deletion/archive operations. Worker listing derives
visibility from the caller's owned attempts; Kafka/fleet infrastructure remains trusted and shared.

Project deletion locks the project, rejects active workflows and removes references in dependency
order, including cyclic current-attempt links, outbox entries, idempotency rows and schedule rows.
It is transactional; deletion does not undo broker history or external effects. Account deletion
applies the same operation to all owned projects. No applied V1–V3 migration is rewritten.
V5 checks active-project state under a shared project lock for new runs/definitions/schedules;
archiving serializes with those submissions, preserves active work and disables recurring schedules.
Version archive is visibility metadata only, not a mutation of published task definitions.

## Account profile and console ownership

V6 adds nullable app_user.full_name for compatibility with existing and OAuth accounts. New
email/password registration requires a trimmed full name; account-scoped PATCH /api/auth/me
updates it without changing sessions or orchestration state. The console uses a route/project
boundary and distinct component keys: API keys and project settings cannot share an identity.
Polling replaces resource data, never stores JSX, and cleans timers on route changes. Account
Settings and platform worker observations are independent of the project selector.
