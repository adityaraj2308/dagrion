# Architecture and consistency model

Pass 2 retains the Pass 1 PostgreSQL/Kafka/outbox design, schema history, APIs, dashboard and examples. Production Java was reformatted and the engine split by transaction responsibility: `SchedulingService`, `AttemptService`, `TaskLifecycle`, `WorkQueue`, `WorkflowService`, `ScheduleService`, and a small `Engine` boundary.

## Old versus new scheduling

| Area | Pass 1 | Pass 2 |
|---|---|---|
| Discovery | Every RUNNING workflow every 500 ms | Indexed `schedule_queue(due_at,run_id)`; bounded drain of due rows |
| Contention | Every scheduler waits on the same workflow row | Due selection locks workflow rows with `FOR UPDATE SKIP LOCKED` |
| Dependencies | One dependency SELECT per pending task | One set-based `NOT EXISTS` check for all pending/retry tasks |
| Dependency outputs | Per dispatch query | One query for successful dependency outputs for the workflow batch |
| Idle/future work | Repeated scans | One durable queue entry timed to next delay, lease or deadline |
| Claims/renewals | Exclusive workflow lock | Shared workflow lock plus task row mutation; siblings can proceed concurrently |
| Fan-in/cancel/capacity | Exclusive workflow lock | Retained; correctness outweighs an unmeasured lock-removal optimization |

This is source-level query analysis, not a measured speedup. `scripts/profile-scheduler.sh` captures old/new `EXPLAIN (ANALYZE,BUFFERS)` and lock waits against real data. No plan/throughput measurements are claimed when Docker is unavailable.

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

Workflow start locks the project before idempotency lookup/insertion. That coarse lock preserves V1 semantics and remains a submission bottleneck within one project. Version creation locks a definition. Periodic schedule firing locks one due schedule with `SKIP LOCKED`, then uses transactional idempotent start. There is no path taking a project lock then that schedule lock, avoiding a lock-order cycle.

## Database model

V1 is unchanged. V2 adds process session IDs, execution budget counters, task delay/priority/jitter, workflow start/deadline/concurrency/lineage, durable due queue, fixed-interval schedules, result quarantine, and attempt timing metadata. Indexes support due-queue ordering, active task lookup, last dispatch envelope, key/project lookup and timing/event queries.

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

SKIP LOCKED can temporarily defer a heavily contended workflow; leases/deadlines remain durable. PostgreSQL clock is authoritative (`clock_timestamp()`), not worker wall time or transaction-start time after a lock wait. No fairness bound is promised. Scheduled intervals coalesce after downtime, so cadence drifts; no catch-up storm is generated. A workflow's locks do not fence external systems. Replica failover, multi-region control planes, durable DB backup/restore and per-tenant execution pools remain deployment concerns.
