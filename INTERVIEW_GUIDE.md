# Defending Dagrion in a backend interview

Start with the failure model, then explain the invariant that closes each failure window.
Distinguish implemented behavior, measured evidence, and future design proposals. The code
references below are relative to `backend/src/main/java/io/dagrion/` unless noted.

## A 2–3 minute whiteboard explanation

“Dagrion runs workflows whose tasks form a DAG. I use PostgreSQL as the source of truth and
Kafka as the transport, because a message reaching a worker does not establish who owns
execution or whether a workflow is complete.

“When a client starts a workflow, one transaction writes the run, task rows, idempotency
record and initial due-queue entry. A scheduler selects due workflows with `SKIP LOCKED`,
locks one workflow, resolves dependencies and capacity, then writes an attempt and outbox
message atomically. The publisher delivers that outbox to Kafka. If it crashes after sending
but before marking the row, the message can repeat; that is expected.

“A worker must claim the current attempt through the API before running a handler. The claim
checks its process session and establishes a lease and task deadline. Heartbeats keep the
worker registered; per-attempt renewals preserve ownership. If the worker disappears, the
scheduler expires the lease and creates a retry when policy allows. A late worker cannot
complete a newer attempt because the database validates attempt, session, state and lease.

“The result also travels through Kafka. The backend commits it before acknowledging the
record, and the worker holds its pending output and capacity until it gets a database receipt.
That matters because a broker acknowledgement is not workflow completion.

“This is at-least-once execution: a worker may perform an external effect and crash before
recording success. I expose a stable task-run key for provider or application idempotency;
I do not claim exactly-once payments or emails.

“I validated 1,000-workflow, 10,000-task local workloads at 1, 5 and 20 workers. Throughput
was about 10.30, 24.00 and 58.94 tasks per second, with no workflow failures or invalid attempt
timing in the final matrix. That is positive but sublinear scaling, not a production capacity
claim. The next measurements would isolate database waits, result processing and Kafka
assignment before changing those correctness boundaries.”

Draw PostgreSQL in the center, scheduler/API on one side, and outbox→Kafka→worker on the
other. Close the worker's claim/renew/receipt loop through the API and its result loop through
Kafka back to PostgreSQL. Explain the atomic boundaries before drawing more services.

## Why PostgreSQL plus Kafka?

PostgreSQL gives transactions, constraints, durable ownership and inspectable workflow state.
Kafka gives retained, partitioned transport and decouples workers from dispatch availability.
Using both creates a dual-write problem, so the outbox is essential. A smaller system could
use PostgreSQL alone; this design accepts another operational dependency to explore durable
message delivery and worker decoupling. Kafka lag is not authoritative workflow backlog.

**Show:** migrations, `WorkQueue`, `Messaging`, `AttemptService`.

## Why an outbox? What failure does it prevent?

Without it, committing task state then failing to send loses the notification; sending first
then rolling back creates a message for nonexistent work. Dispatch writes attempt/state/outbox
in one DB transaction. A separate publisher locks unsent rows, queues up to 100 sends, awaits
all broker acknowledgements and batches sent markers. A send-before-mark crash repeats delivery,
so the consumer must tolerate duplicates. Producer idempotence does not atomically couple
PostgreSQL's commit with Kafka's acknowledgement.

## What exactly does at-least-once mean? Why not exactly-once?

The same logical task may execute physically more than once, especially after lease loss.
An attempt's accepted DB completion is guarded; that is different from exactly-once external
side effects. A payment can succeed immediately before worker death. Use the stable task-run
key in a provider API, or atomically insert a unique effect record with the application's
business update. Deduplicating a key before an unrelated remote call is not sufficient.

Kafka transactions cannot include arbitrary payment providers, email servers and DB writes.
Dagrion deliberately exposes this boundary rather than naming producer idempotence “exactly once”.

## How are duplicate dispatches and results handled?

A dispatch grants no authority. A transactional claim checks DISPATCHED state, current attempt,
lease and session; concurrent claims have one winner. Once claimed, Kafka offset commit can
precede handler completion because DB leases own recovery. Duplicate results see a terminal,
stale, expired or non-current attempt and do not transition again. Results from different
partitions need not be ordered at the workflow level: the workflow lock and stored DAG decide.
Malformed envelopes are quarantined by source topic/partition/offset, storing a hash/reason.
Infrastructure exceptions propagate so the record is retried instead of acknowledged.

**Show:** `AttemptService.claim/result`, `ResultConsumer`, `TaskLifecycle.move`.

## How are stale workers fenced?

Each process registers a session UUID. A live worker ID cannot be stolen by a different session;
rotation after offline/stale registration invalidates old-session operations. A result must
also match the current attempt, RUNNING task, valid lease and deadline. Session row locks close
the check-versus-rotation race. Fencing prevents stale writes to Dagrion; it does not stop a
paused process from touching an external system that does not implement compatible fencing.

## What happens if a worker crashes?

Before claim: the 30-second dispatch lease expires and the same envelope/attempt is resent.
After claim: its 15-second lease expires, the scheduler records a timeout and applies retry
policy. An external effect may already have occurred. Recovery depends on scheduler/API/DB
availability and backlog; lease duration is not a promised end-to-end recovery time. Worker
fleet OFFLINE detection is a separate 30-second heartbeat condition checked periodically.

## What happens if a scheduler crashes?

An uncommitted workflow transaction rolls back and releases its lock. Committed due entries,
leases, attempts and outbox remain durable. Another scheduler can select due work with
`SKIP LOCKED`. There is no leader-election requirement for this DB-coordinated queue. A scheduler
crashing after committing dispatch does not lose the outbox notification.

## What if Kafka is unavailable? What if PostgreSQL is unavailable?

With Kafka down, unsent outbox rows remain. Already claimed workers retain results and renew
while the API/database remain available. The absolute task/workflow deadlines still apply.
With PostgreSQL down, new claims and renewals cannot be authorized; unacknowledged result
records retry. Long outages can lead to lease expiry and repeated execution after recovery.
Backlog, resource exhaustion and retention are operational limits; “durable” does not mean
unlimited buffering or uninterrupted progress through every dependency outage.

## Why database result receipts?

A Kafka acknowledgement says the broker accepted the record. It says nothing about whether the
result consumer committed a valid workflow outcome. Workers keep pending output, capacity and
renewals until a terminal DB receipt or ownership rejection. Java publishes immediately after
execution and retries in maintenance; Python publishes in maintenance. Pending results impose
backpressure. They are held in memory: a worker crash still requires re-execution/reconciliation.

## How do retries, backoff and jitter work?

`execution_count` increments only on accepted claim and is compared with `maxAttempts`.
Handler failures can be retryable or non-retryable; timeouts also consume a claimed execution.
The retry policy applies bounded exponential delay with downward jitter. RETRY_WAIT has a
durable due time. Exhaustion or non-retryable failure dead-letters the task, fails the workflow
and cancels unfinished siblings. Infrastructure redispatch of an unclaimed attempt reuses its
identity and does not spend application retry budget; workflow deadlines bound indefinite waiting.

## How does SKIP LOCKED help? What does it not guarantee?

The scheduler joins indexed due entries to workflow rows and locks one workflow with
`FOR UPDATE OF r SKIP LOCKED`. Other schedulers can work on different workflows rather than
waiting on the same row. All progression/capacity decisions for one run remain serialized.
It is not a fairness guarantee; hot locked workflows can be deferred. Inspect real plans and
lock waits with representative data, not just an index declaration or an empty queue.

## Where are consistency and serialization boundaries?

Transactions run at PostgreSQL's default READ COMMITTED. Scheduler, accepted results and
cancellation acquire an exclusive workflow lock. Claims/renewals acquire a shared workflow
lock and session lock, followed by task-row mutation. The shared lock permits sibling claims
while excluding workflow closure. Conditional transitions and constraints remain guards.

Starts serialize per project/idempotency key through a transaction-scoped advisory lock;
there is no longer a project-wide start lock. Version creation locks its definition. The
outbox holds selected row locks while waiting for Kafka. No atomic transaction includes the
worker handler or external effect. A single wide workflow still concentrates result fan-in.

## How is submission idempotency different from handler idempotency?

Submission keys identify one intended run within a project. The same key and digest return the
same committed run; conflicting payload/options are rejected. They cannot guarantee exactly-once
handler effects. Each logical task has a stable effect key across its attempts. A manual replay
creates a new workflow and new task keys, so it may repeat earlier successful external effects.
Keep the original submission key after an ambiguous network response; don't generate a new one.

## Why is scaling sublinear? What do the measured results prove?

The owner-verified local matrix reached 10.30/24.00/58.94 tasks/s at 1/5/20 registered workers:
about 2.33× and 5.72×, not 5× and 20×. Six task partitions limit assigned consumers; DB lock/SQL
work, sequential claim/commit, result consumption and three-second receipt polling impose costs.
No profiler evidence apportions these effects. Registered processes are not assigned consumers.

Every final cell completed 10,000 tasks with zero workflow failures/submission errors and no
invalid attempt timing. These zero-delay independent tasks do not predict long-running work,
large payloads, wide fan-in, downtime behavior or production traffic. Exact hardware/raw artifacts
were not included in the release handoff; be candid about that when presenting the numbers.

## What did the timestamp bugs teach you?

`now()` is fixed at transaction start; `clock_timestamp()` describes an operation's wall time.
Mixing them made dispatch appear earlier than eligibility. V3 fixes runtime event defaults.
A later VM wall-clock regression produced one completion-before-claim sample; accepted results
now use one event timestamp bounded below by `started_at`, shared by finish and receipt.
That preserves a causal invariant, not a globally monotonic clock. The benchmark does not
clamp invalid samples. Keep missing distributions separate from real zero-duration observations.

## What would you change for 100× traffic?

First measure due-query plans, connection saturation, lock wait, outbox backlog, partition
assignment and result-consumer lag on a workload that matters. Then consider bounded result
consumer concurrency, batched claim/receipt APIs, worker poll/commit batching, retention and
incremental metric rollups. Increase partitions deliberately, preserving per-task keys.

For wide workflows, consider dependency counters or separate coordination state only after
proving atomic decrement, duplicate handling, cancellation and completion races. Add admission
control before making unbounded queues faster. Benchmark each change against correctness and
fault suites; a 100× target is a proposal, not a delivered capability.

## How would you shard? What moves to Redis or another scheduler service?

A project/run ownership shard is a natural starting point: keep a workflow's tasks, attempts,
due entry, outbox and idempotency authority together. Route requests/results by ownership and
avoid cross-shard DAGs initially. Migration and rebalancing need explicit fencing/epochs so
old/new owners cannot both authorize work. This is future design, not implemented sharding.

Redis could cache reads or hold disposable rate-limit state; it must not silently become the
only owner of leases or due work without a new correctness model. Kafka can partition transport
and carry events for analytics, but cannot replace transactional dependency/cancellation state
merely by moving more logic into consumers. Scheduling already runs in a separate Compose
process; splitting code/deployment further only helps if it removes a measured resource boundary.

## What trade-offs did you deliberately accept?

- At-least-once effects with explicit application idempotency rather than an unverifiable promise.
- Per-workflow serialization for clear cancellation/fan-in/capacity races.
- A shared trusted worker fleet and revocable user sessions rather than tenant sandboxing.
- Single DB/broker Compose topology, no HA claim or recovery SLO.
- Cooperative cancellation, finite deadlines and in-memory result buffering.
- Retained-history SQL metrics, fixed-interval schedule coalescing and bounded drains rather than
  a large scheduling/analytics platform.

## A credible walkthrough

Start the documented stack and readiness check. Register a real account, create a project and
publish a small DAG for compatible worker task types. Explain parallel roots and dependency
progression using the definition you supplied. Inspect attempts, ownership and timestamps.
For recovery, use the explicit verification overlay on a separate disposable stack; explain
that injected faults are test fixtures excluded from normal workers. Never represent a mockup,
a planned check or a static screenshot as a successful live execution.
