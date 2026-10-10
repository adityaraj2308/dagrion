# Delivery semantics and wire protocol v2

Dagrion provides **at-least-once execution**, not exactly-once effects. Application-level idempotency, durable scheduler state, claim fencing, and result deduplication solve different failure windows.

## Message flow

1. Scheduler commits task attempt, task state, lease and outbox atomically in PostgreSQL.
2. Publisher locks unsent rows with `SKIP LOCKED`, sends Kafka with `acks=all`/producer idempotence, queues a bounded batch of up to 100 sends, waits for all acknowledgments, and batches sent markers in the same transaction. A crash between broker send and database commit repeats the message.
3. A worker consumes with auto-commit disabled, claims by attempt/worker/session over HTTP, submits accepted execution, and commits the dispatch offset. Once claimed, the durable lease owns recovery even if that offset is committed before execution ends.
4. Generic handlers receive input, direct dependency outputs, attempt count, and stable task-run effect key.
5. The Java worker publishes immediately after execution and retries during maintenance; the Python worker publishes during maintenance. Both keep renewing ownership while results are pending. Result consumer validates the envelope, locks/updates PostgreSQL, then acknowledges Kafka. Worker polls a database receipt; only a terminal receipt or rejected ownership releases result-pending capacity.
6. Duplicate/stale results make no transition. Invalid envelopes are inserted once into `rejected_result` keyed by topic/partition/offset; only hash/reason are retained. Database/network failures propagate and retry without acknowledging the offset.

## Topics

| Topic | Key | Group |
|---|---|---|
| `dagrion.tasks.<registered-type>` | stable task-run UUID | one competing group per logical capability fleet |
| `dagrion.results` | stable task-run UUID | `dagrion-results-v1` |

Any validated task type is supported; e-commerce types are not special in the engine or SDK. Local demo topics are provisioned by `infra/topics.sh`. Provision custom topics explicitly in production; local Kafka auto-creation is a convenience. Local topics have six partitions and replication factor one. Twenty workers do not imply twenty-way consumer assignment for a single six-partition topic: local worker execution is concurrent, but some consumers will be idle. Benchmark this boundary and increase partitions deliberately when appropriate.

Ordering is per task partition key, not per workflow. Dependencies and current ownership are enforced by PostgreSQL, not assumptions about Kafka arrival order. Distinct worker groups can see the same dispatch, but the database still has one normal claim winner.

## Envelopes

Dispatch envelope:

```json
{"attemptId":"uuid","taskRunId":"uuid","runId":"uuid","taskKey":"BuildIndex","type":"BuildIndex","attempt":1,"idempotencyKey":"stable-task-run-uuid","input":{},"dependencies":{}}
```

Result v2 adds a required session and optional failure classification:

```json
{"attemptId":"uuid","workerId":"worker-a","sessionId":"process-uuid","success":false,"retryable":false,"output":{},"error":"Invalid dataset"}
```

Missing `retryable` means true. Missing ownership fields or a non-boolean success flag are malformed. Outputs must be JSON objects <=64 KiB. Error strings are bounded in persisted attempts. Registration sends `{workerId,supportedTypes,sessionId}`; claim/renew/receipt send `{attemptId,workerId,sessionId}`; heartbeat/offline send `{sessionId}`. Workers from both languages follow the same protocol. Upgrade older workers together with the backend; ownership fields are intentionally required rather than silently bypassed for old clients.

## Idempotency namespaces

User start keys contain 1–200 visible ASCII characters and are scoped to a project. Canonical object-key ordering ensures equivalent object ordering hashes identically; array order and numeric representations remain meaningful. Start time, timeout and concurrency options participate in the digest when explicitly supplied. Default requests retain their V1 hash, so an existing key still resolves after migration. Keys have no expiry. Transaction-scoped per-project/key advisory locking orders competing submissions; the database unique key and request digest remain the durable guard.

The REST start route reserves `schedule:` and `replay:` prefixes. Interval schedules use schedule ID + occurrence time; replay uses a hash of original run + caller key. A new intended execution uses a new key. Do not silently generate a fresh key when retrying an ambiguous network failure.

## External effects

Use the stable task-run key in a provider idempotency API, or a unique effect row in the **same transaction** as your application's database change. The Python index/publication examples demonstrate transactional SQLite uniqueness. A key inserted before an unrelated remote side effect is not enough: a crash between them can skip or duplicate the effect. If a provider cannot deduplicate, use reconciliation/compensation and expose uncertainty to your application.

Fencing is enforced on Dagrion's state. It cannot prevent a paused old process from charging a card unless the payment system also validates an idempotency/fencing token. Producer idempotence and Kafka transactions alone cannot atomically include arbitrary external systems.
