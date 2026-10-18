# Java and Python SDKs

## Worker ownership: operator-managed infrastructure

Dagrion uses model A: the installation operator deploys the shared worker fleet. Normal users
create projects, publish workflows using supported task types, and submit runs. They do not
register workers or retrieve `WORKER_SECRET`. Project API keys authorize application submission
and inspection; they are not worker credentials. There is no project-scoped worker credential
mechanism. The worker examples below are for installation operators and trusted handler authors.
The operator supplies fleet credentials privately and controls Kafka access. Do not expose them
through account settings, project APIs, documentation examples or browser builds.

Request a new capability from the operator when the platform lacks a handler. This deliberate
shared-fleet model preserves the existing session/lease/claim/result protocol.


Both worker SDKs support arbitrary handler names matching `[A-Za-z0-9_-]{1,80}`. They own Kafka polling, database claim, process registration, task lease maintenance, result publication/republication, receipt polling, consumer offsets and graceful shutdown. Handlers own the external idempotency contract.

## Python worker

```sh
pip install ./sdk/python
```

```python
import os, uuid
from dagrion import Worker, NonRetryableError

worker = Worker('data-' + str(uuid.uuid4()), 'http://localhost:8080',
                os.environ['WORKER_SECRET'], bootstrap='localhost:9092',
                group='my-data-fleet', concurrency=4)

@worker.handler('Normalize')
def normalize(ctx):
    ctx.check_lease()
    documents = ctx.input.get('documents')
    if not isinstance(documents, list):
        raise NonRetryableError('documents must be a list')
    # If writing externally, use ctx.idempotency_key at the provider/transaction.
    return {'documents': [str(value).strip().lower() for value in documents]}

worker.run()
```

`ctx.dependencies` contains direct parent outputs. `ctx.job['attempt']` is the attempt number. Return a JSON-serializable dict <=64 KiB. Ordinary exceptions retry; `NonRetryableError` dead-letters immediately. Call `check_lease()` between interruptible steps. Native calls that ignore cancellation may continue; isolate them in processes when necessary. SIGTERM drains for up to 25 seconds, but Python cannot forcibly terminate arbitrary running threads; the container grace period is the ultimate bound.

`workers/python/worker.py` runs in the `python` Compose profile. Its real `Sha256Text` handler validates a text field and returns its UTF-8 SHA-256 digest. It creates no workflows or accounts.

## Python application client

```python
from dagrion import Client
client = Client('http://localhost:8080', api_key='your-project-key')
run = client.submit(project_id, version_id, {'documents': ['hello']},
                    idempotency_key='import-2026-10-08', maxConcurrency=4, timeoutSeconds=600)
print(client.status(run))
client.cancel(run)
```

`Client.login(base,email,password)` returns a JWT client. `request` supports definition/version/schedule management. HTTP failures raise `ApiError(status,body)`; transport exceptions preserve ambiguity. Reuse the original submission key after a lost response.

## Java worker

Depend on Gradle project `:sdk:java` in this repository. The SDK is a plain Java library, not a Spring container requirement.

```java
Worker worker = new Worker("custom-" + UUID.randomUUID(), "http://localhost:8080",
    System.getenv("WORKER_SECRET"), "localhost:9092", "custom-fleet", 4);
worker.handler("Normalize", context -> {
    context.checkLease();
    if (!context.input().has("text")) throw new Worker.NonRetryableException("Missing text");
    return Map.of("text", context.input().path("text").asText().trim());
});
worker.run();
```

Use `context.idempotencyKey()` for external deduplication. The worker at `workers/java` registers `Sha256Text` through this generic SDK; the platform has no task-type whitelist. The client/worker know the shared wire protocol; application handlers do not need Kafka APIs.

## Java application client

```java
DagrionClient client = new DagrionClient("http://localhost:8080", System.getenv("DAGRION_API_KEY"));
UUID run = client.submit(projectId, versionId, inputPayload, submissionKey);
System.out.println(client.status(run));
client.cancel(run);
```

`DagrionClient.login` authenticates; `bearer` accepts an existing JWT. `define` / `publish` create definitions/versions. `request` exposes additional REST operations without waiting for convenience methods. `ApiException.status` distinguishes authorization, validation, conflict and rate limits. Tokens expire; applications must refresh credentials by logging in again. No automatic non-idempotent retry is hidden in the client.

## Deployment and operational contract

Advertised Kafka listeners must be reachable from workers. Default Compose Kafka is internal `kafka:9092`; host examples need a host-advertised listener or run inside the Compose network. Keep one consumer group per competing capability fleet and provision each new topic. Use unique worker IDs; session ID is generated per process and required on ownership calls.

Leases are maintained while outputs wait for PostgreSQL receipts. Pending results consume worker capacity, providing backpressure when result processing stalls. Result buffering is in memory; a process crash re-executes through lease recovery. Do not store secrets in outputs/errors. Kafka and worker secret access grant trusted execution privileges.

Limits: no circuit breaker, provider retry wrapper, token refresh service, per-handler sandbox, persistent local result journal, or automatic end-to-end handler tracing. The worker wire protocol is v2; package/project release numbering is separate. Compatibility changes require protocol tests.

### Pre-CI robustness notes

Both workers recheck capacity after Kafka polling; buffered records delivered across a pause/rebalance are sought back without claiming or committing. Handler exceptions become failure results; lease/result HTTP failures retain pending work for subsequent maintenance. Kafka publication does not release ownership. Python shutdown snapshots active work under its lock before cooperative cancellation. Java shutdown marks outstanding contexts lost and closes transports even if shutdown is interrupted. Startup transport failure closes an already-created consumer.

Broker clients perform their native reconnects. An unhandled poll/claim/commit failure exits the worker; Compose restarts it and leases recover abandoned work. This is process-level recovery, not an unlimited in-process retry guarantee. Maintenance is sequential per worker, so high concurrency combined with slow HTTP/broker calls can still outlast leases; tune concurrency and measure under outages. Backend receipts and attempt fencing protect stored state, but external effects still require idempotency.

## Wire envelopes and task lifecycle

A dispatch carries `attemptId`, `taskRunId`, `runId`, `taskKey`, `type`, `attempt`,
`idempotencyKey`, `input` and `dependencies` (a map of direct-parent task keys to outputs).
The worker registers its supported types and a fresh process session, consumes the matching
`dagrion.tasks.<type>` topics, then asks the backend to claim the attempt. A Kafka message alone
is not authority to execute. Use matching consumer groups for replicas of the same capability.

On completion the SDK publishes `attemptId`, `workerId`, `sessionId`, `success`, `output`,
`error` and `retryable` to the results topic. Output must be a JSON object within 64 KiB. The SDK
continues lease renewal/result publication until it observes a database receipt or loses its
attempt. Heartbeats run roughly every three seconds; execution leases are 15 seconds and worker
offline detection uses a 30-second threshold. Task deadlines and workflow deadlines independently
bound execution. Do not equate attempt number with execution retry budget: unclaimed redispatch
reuses an attempt, while actual claims consume execution budget.

The normal Java and Python workers implement the same pure `Sha256Text` handler. For custom
side effects, build your own handler and atomically deduplicate by the stable effect key in the
destination system. A crash after an external effect but before a durable result can execute the
handler again. Do not use attempt ID as your external effect key. Replay intentionally receives
a new task-run/effect key and may repeat previously successful effects.
