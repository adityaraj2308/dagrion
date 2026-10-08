# Dagrion interview guide: reasoning about durable execution

## Start with the invariants

A logical task has one stable task-run ID and may have many physical attempts. A workflow refers to an immutable DAG version. No child becomes READY until all its direct parents succeeded. Only the current unexpired RUNNING attempt owned by the registered worker session may complete. Terminal workflow state cannot be reopened by a late event. State changes and the messages needed to continue them are committed together through a PostgreSQL outbox.

These are narrower, defensible claims than “the system never duplicates anything.” Correctness must be stated at the boundary where it is enforced. Dagrion fences database state; an external payment system is a separate authority.

## At-least-once versus exactly-once

Suppose a worker charges a payment, then dies before publishing success. The scheduler cannot distinguish that from a worker dying before the charge. Retrying can duplicate the charge; not retrying can lose the charge. A durable lease makes progress possible, but it does not reveal the remote outcome.

The application must send a stable task-run key to a provider that stores the effect and key atomically, or implement a unique-key transaction around its own database change. Attempt ID is the wrong deduplication key because it changes on recovery. A key stored separately before a remote call is also insufficient: death between the key write and effect can turn an ambiguous operation into a permanent skip.

Kafka “exactly-once” transactions can coordinate Kafka input offsets and Kafka output records within their supported boundaries. They cannot automatically include a payment provider, filesystem, PostgreSQL row and email server in the same atomic commit. Dagrion intentionally claims at-least-once execution, with idempotency and reconciliation at effects.

## Why Kafka duplicates happen

The outbox publisher sends to Kafka and receives acknowledgment. It then dies before committing `sent_at` in PostgreSQL. The next publisher sees an unsent row and resends it. Kafka producer idempotence reduces duplicate sends within a producer's protocol but does not make the database transaction atomic with a later restarted producer.

A consumer can commit its database result then crash before committing its Kafka offset. Kafka redelivers that result. Dagrion checks current attempt, owner session, state and lease; the second result finds a terminal/noncurrent attempt and makes no state change. A message being well-formed does not make it current.

Malformed data is a separate problem from transient infrastructure failure. Invalid envelopes are quarantined by source topic/partition/offset, storing a hash and bounded reason rather than arbitrary payloads. A database failure propagates so the consumer does not acknowledge uncommitted work. Treating every exception as a malformed message would silently lose results.

## Leases are temporary ownership, not a liveness oracle

A lease is an expiration time in the database. Workers renew while actively executing or waiting for a result receipt. The scheduler can reclaim after expiry without needing a reliable network failure detector. A slow GC pause, partitioned connection, saturated API and a dead process can all look identical.

Consequently, two physical workers may overlap after one loses its lease. The former worker may still run. Session UUID plus attempt UUID fences its Dagrion result, but cooperative `checkLease` calls cannot revoke an already executing external request. Some workloads require child-process isolation, provider fencing, or compensation.

Database time governs ownership. Mutation/expiry comparisons use `clock_timestamp()` instead of a worker clock. Due-work index queries use stable `statement_timestamp()` so they can have an index range bound without inheriting a transaction-start timestamp from a long lock wait.

## Worker identity versus process identity

`worker-03` is a reusable operational name. It is not a unique process lifetime. A restarted process generates a new session UUID. Registration rejects replacement of a live session; heartbeat/offline/claim/renew/result must carry the current generation. Otherwise an old process can keep its reused name alive or report a result as a replacement process.

Session checks also need concurrency protection. A read-then-update outside a transaction leaves a window for registration to rotate ownership. Claims/results take a shared worker-row lock while validating the session; registration's update conflicts with that lock. This is logical fencing inside the database, not a substitute for credential isolation.

## Scheduler races and transaction boundaries

Two schedulers may discover the same due workflow. `FOR UPDATE OF workflow_run SKIP LOCKED` ensures one owns progression while the other skips it. The owner checks state, claims capacity, creates attempts and writes outbox rows in one transaction. If it crashes, PostgreSQL rolls back; no in-memory handoff is needed.

The queue is durable. Creation writes its first wake; results wake progress; claims move a lease wake earlier; scheduler recomputes the next due time before commit. All exclusive progression paths coordinate on the same workflow row. Renewal may cause a redundant early wake, but cannot cause a later missed expiry. A design that separately deletes a queue item and commits state can lose wakeups; keep them in one transaction.

`SKIP LOCKED` trades waiting for throughput and can defer contended rows. It is not a fairness guarantee. Bounded batches prevent one scheduled invocation from monopolizing the thread, but an extreme hot workflow or database overload still needs measurement and admission control.

## Why retain part of the workflow lock

Pass 1 serializes tick, claim, renewal and completion on one exclusive workflow lock. This is easy to reason about but limits wide workflows. Pass 2 allows multiple shared workflow locks for claims/renewals, followed by task-row ownership. Different task claims proceed concurrently, while cancellation cannot pass them unnoticed.

The lock must be `FOR SHARE`, not only `FOR KEY SHARE`: ordinary status updates must conflict. Two workers claiming one task still contend on that task row; one sees DISPATCHED and wins, the other rechecks the updated state and loses.

Scheduling, result fan-in and cancellation retain an exclusive workflow lock. Removing it would require a replacement proof for sibling completion races, terminal completion, retry/failure cancellation and capacity slots. Possibilities include transactional dependency counters, run epochs, explicit semaphore rows and compare-and-set terminal transitions. Each adds recovery and reconciliation complexity. The project does not pretend that deleting `FOR UPDATE` is itself a scalability improvement.

## Query efficiency and the due queue

The old scheduler repeatedly visits every RUNNING run and issues per-task dependency reads. Most work can be idle: a delayed start tomorrow, a retry next minute, a healthy leased task. Pass 2 stores the earliest useful wake in an indexed queue. Its discovery query touches due work rather than asking every run whether anything changed.

Dependency promotion uses a set-based `NOT EXISTS` anti-join against nonsuccessful parents. Dependency outputs are loaded once for the dispatch batch. Writes remain proportional to real attempts and journal/outbox rows: batching reads does not remove the need to durably record actual work.

An index declaration is not a benchmark. Inspect `EXPLAIN (ANALYZE,BUFFERS)` with representative idle/due populations, verify row estimates and index use, and count database round trips. Test both many small workflows and one wide workflow; they stress different locks. The included profiler and concurrency tests support that investigation; no numbers are invented.

## Application retries versus unavailable infrastructure

An unclaimed Kafka dispatch is not an application execution. Spending a max-attempt budget every 30 seconds while no worker exists can dead-letter valid work before it ever runs. Pass 2 reuses the same unclaimed attempt envelope and advances its dispatch lease. `execution_count` increments only on claim.

After a claim, a crash is an ambiguous execution and does consume a budget. It may already have performed effects. A workflow-wide deadline bounds prolonged infrastructure unavailability separately. Retryable failures use capped exponential backoff with downward jitter; non-retryable validation failures dead-letter immediately. This classification is supplied by handlers, so integration authors must use it carefully.

Jitter spreads synchronized retries, but it does not solve a permanently overloaded provider. Retry storms also require finite budgets, backpressure, rate limits, admission control and often provider circuit breakers. Dagrion includes bounded budgets and worker capacity; a general circuit-breaker/adaptive concurrency system is not included.

## Results and backpressure

A worker used to release its lease immediately after Kafka publish. A delayed consumer could then allow the scheduler to retry even though a valid result was waiting in the broker. Pass 2 retains output and capacity, renews the lease and republishes until it receives a terminal database receipt.

This reduces avoidable repetitions when the result consumer is slow and the lease API is available. It cannot protect ownership through an API outage longer than the lease or through the absolute task deadline. Pending results occupy worker slots; that is deliberate backpressure instead of accepting an unbounded set of jobs whose outcomes cannot be committed. Receipt polling has cost and latency, which must be included in benchmarks.

The buffers are in memory. A local persistent result journal could reduce recovery work but introduces lifecycle, retention and trust concerns. It would still not eliminate external-effect ambiguity if the process dies between the effect and journal write.

## Kafka partitioning and capability groups

Dispatch topics are per task type. Registered handlers subscribe to their types, and competing workers share a logical group. Task-run UUID is the message key: retries/duplicates for a task share a partition, while independent branches can use other partitions. Results use the same logical key.

Consumer partitions bound poller assignment, not the number of worker threads already executing claimed jobs. Adding twenty consumers to a six-partition topic leaves some idle; it is dishonest to interpret “20 replicas” as twenty-fold processing capacity. Change partition count deliberately and record it alongside worker concurrency, payload size, DB resources and broker settings.

Global workflow ordering is neither promised nor needed. PostgreSQL dependency state is authoritative when Kafka messages are reordered or duplicated. A different consumer group sees its own copy of a topic; database fencing still prevents a normal duplicate claim, but unnecessary groups add load.

## Timeouts, cancellation and manual replay

A lease answers whether ownership is fresh; an execution deadline answers whether a task is allowed to keep running at all. A healthy heartbeating infinite loop must still hit its deadline. A workflow deadline bounds delay/retry/infrastructure waiting at a larger scope.

Cancellation commits terminal logical state and fences later results. External effects may finish afterward, so cancellation is not rollback. Fail-fast DAG failure similarly cancels unfinished siblings. Compensation is a separate application workflow, not a status flip.

Manual retry creates a new run with lineage and intact old attempts. This is safer than reopening a terminal task without reevaluating descendants, but it can repeat previously successful predecessors with new effect keys. The dashboard explains this. A selective redrive feature would need explicit descendant invalidation and effect-reuse semantics before it could be considered safe.

## Bottlenecks and a 10× / 100× plan

For an order-of-magnitude increase, first measure: project start-lock wait, workflow result-lock wait, due-queue query plans, outbox round trips, broker partition utilization, worker pending-receipt occupancy, JDBC pool saturation, WAL/storage latency and metrics aggregation cost. Increase workers only if work is worker-bound. Increase partitions only when assignment is the constraint. Tune bounded batches and payload sizes from evidence.

At much larger scale, retained-history scans, a single database writer, project-level start serialization and wide-workflow locks are likely boundaries. Consider project-scoped idempotency insert/unique-conflict handling instead of a whole project lock; partition/prune event/outbox tables; incremental metrics rollups; sharded due queues; tenant admission controls; and a carefully proven dependency-counter/run-epoch design. Each must keep the atomic wakeup/outbox and fencing invariants.

For a further order-of-magnitude change, decide whether tenancy provides a natural partition key and whether cross-shard workflows are actually required. Keep workflow ownership on one authority if possible. Cross-region active/active execution adds consensus, clock/failover and effect-fencing problems; it is not just more scheduler replicas. Backups, point-in-time recovery, broker replication, TLS/ACLs and operational drills matter as much as raw dispatch throughput.

There are no fabricated 10× or 100× capacity promises here. These are hypotheses and design options to test with the included reproducible workloads and fault cases.
