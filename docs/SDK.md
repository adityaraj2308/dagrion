# Java and Python SDKs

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

`workers/python/examples.py` is runnable in the `python` Compose profile and demonstrates a real hashing/index pipeline plus simulated video processing. SQLite deduplication is transactionally local to the shared demo file, not a substitute for a multi-host production datastore.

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

Use `context.idempotencyKey()` for external deduplication. The e-commerce application at `workers/java` now registers handlers through this generic SDK; the platform contains no five-type whitelist. The client/worker know the shared wire protocol; application handlers do not need Kafka APIs.

## Java application client

```java
DagrionClient client = new DagrionClient("http://localhost:8080", System.getenv("DAGRION_API_KEY"));
UUID run = client.submit(projectId, versionId, Map.of("orderId", "order-1"), "order-1-fulfillment");
System.out.println(client.status(run));
client.cancel(run);
```

`DagrionClient.login` authenticates; `bearer` accepts an existing JWT. `define` / `publish` create definitions/versions. `request` exposes additional REST operations without waiting for convenience methods. `ApiException.status` distinguishes authorization, validation, conflict and rate limits. Tokens expire; applications must refresh credentials by logging in again. No automatic non-idempotent retry is hidden in the client.

Runnable submit example:

```sh
export DAGRION_API_KEY='your-project-key'
./gradlew :sdk:java:submitExample -PexampleArgs='PROJECT_UUID VERSION_UUID order-1 stable-key'
```

## Deployment and operational contract

Advertised Kafka listeners must be reachable from workers. Default Compose Kafka is internal `kafka:9092`; host examples need a host-advertised listener or run inside the Compose network. Keep one consumer group per competing capability fleet and provision each new topic. Use unique worker IDs; session ID is generated per process and required on ownership calls.

Leases are maintained while outputs wait for PostgreSQL receipts. Pending results consume worker capacity, providing backpressure when result processing stalls. Result buffering is in memory; a process crash re-executes through lease recovery. Do not store secrets in outputs/errors. Kafka and worker secret access grant trusted execution privileges.

Limits: no circuit breaker, provider retry wrapper, token refresh service, per-handler sandbox, persistent local result journal, or automatic end-to-end handler tracing. The worker wire protocol is v2; package/project release numbering is separate. Compatibility changes require protocol tests.

### Pre-CI robustness notes

Both workers recheck capacity after Kafka polling; buffered records delivered across a pause/rebalance are sought back without claiming or committing. Handler exceptions become failure results; lease/result HTTP failures retain pending work for subsequent maintenance. Kafka publication does not release ownership. Python shutdown snapshots active work under its lock before cooperative cancellation. Java shutdown marks outstanding contexts lost and closes transports even if shutdown is interrupted. Startup transport failure closes an already-created consumer.

Broker clients perform their native reconnects. An unhandled poll/claim/commit failure exits the worker; Compose restarts it and leases recover abandoned work. This is process-level recovery, not an unlimited in-process retry guarantee. Maintenance is sequential per worker, so high concurrency combined with slow HTTP/broker calls can still outlast leases; tune concurrency and measure under outages. Backend receipts and attempt fencing protect stored state, but external effects still require idempotency.
