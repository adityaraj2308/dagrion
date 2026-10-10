# Dagrion

**Durable workflow orchestration with PostgreSQL, Kafka, and fenced workers.**

Dagrion executes dependency-aware task graphs and recovers work when processes fail.
PostgreSQL owns workflow state and scheduling decisions; Kafka transports dispatches and
results; Java and Python workers execute application handlers. A React console exposes
runs, dependencies, attempt history, worker registrations, failures, and metrics.

The engineering problem is the failure window between *doing work* and *recording its
outcome*. Dagrion makes those windows explicit through durable state, transactional
outbox delivery, leases, process sessions, idempotent transitions, and database receipts.
It provides **at-least-once execution**, not exactly-once external effects.

## Architecture

```mermaid
flowchart TD
  C["Clients and React console"] --> A["Spring Boot API"]
  A --> P[("PostgreSQL: runs, attempts, due queue, outbox")]
  S["Scheduler replicas"] --> P
  P --> O["Outbox publisher"]
  O --> K["Kafka task topics"]
  K --> W["Java / Python workers"]
  W -->|"claim, renew, receipt"| A
  W --> R["Kafka results"]
  R --> B["Result consumer"]
  B --> P
```

Compose runs API/messaging and scheduling as separate processes using the same backend
image. Scheduling is database-coordinated; additional replicas claim due workflows with
`FOR UPDATE SKIP LOCKED`. Kafka messages are notifications of durable attempts, not the
source of task ownership. [Architecture and transaction boundaries](ARCHITECTURE.md).

## Guarantees and execution lifecycle

- **Atomic creation and dispatch:** workflow creation includes tasks, idempotency record
  and initial due entry. Dispatch includes attempt, task state and outbox in one transaction.
- **Durable scheduling:** dependencies, scheduled starts, task delay, priorities and per-run
  concurrency determine eligibility. A due queue tracks the next useful wakeup.
- **Fenced ownership:** a claim must match the current attempt and live worker session.
  Leases, deadlines and terminal state checks reject stale completions.
- **Recovery:** unclaimed dispatches are resent without spending execution budget. Claimed
  failures/timeouts use bounded exponential backoff with jitter, then dead-letter the task.
- **Duplicate tolerance:** stable submission keys deduplicate creation; guarded state changes
  make duplicate dispatches/results safe for stored engine state.
- **Receipt protocol:** workers retain pending results and capacity until the database
  acknowledges a terminal attempt. A Kafka acknowledgement alone is insufficient.

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> READY: Dependencies satisfied
  READY --> DISPATCHED: Due and capacity available
  DISPATCHED --> RUNNING: Fenced claim
  RUNNING --> SUCCEEDED: Accepted result
  RUNNING --> FAILED: Handler failure
  RUNNING --> TIMED_OUT: Lease or deadline
  FAILED --> RETRY_WAIT: Retryable, budget remains
  TIMED_OUT --> RETRY_WAIT: Budget remains
  RETRY_WAIT --> READY: Backoff elapsed
  FAILED --> DEAD_LETTERED: Non-retryable or exhausted
  TIMED_OUT --> DEAD_LETTERED: Exhausted
```

The diagram shows the main execution path; cancellation can terminate nonterminal work.
Dead letters fail the workflow and cancel unfinished siblings. Replay creates a new run,
with new effect keys; it can repeat previously successful effects.
[Delivery semantics](DELIVERY_SEMANTICS.md) · [Failure/recovery model](FAILURE_MODEL.md).

## Measured local benchmark

Each intermediate cell completed **1,000 workflows × 10 independent tasks = 10,000 tasks**.
Results below were verified locally by the project owner and supplied for this release pass.
They were not rerun in the documentation environment.

| Workers | Tasks/s | Workflows/s | Elapsed (s, approx.) | Relative to 1 worker |
|---:|---:|---:|---:|---:|
| 1 | 10.302969 | 1.030297 | 970.594 | 1.00× |
| 5 | 23.997044 | 2.399704 | 416.718 | 2.33× |
| 20 | 58.937244 | 5.893724 | 169.672 | 5.72× |

Every final cell completed with **zero workflow failures, submission errors, negative
scheduling samples and invalid attempt timestamp ordering**. Scaling was positive and
sublinear. This is local no-op task evidence, not a production capacity claim. Exact CPU,
RAM, Docker resource limits and raw run artifacts were not included in the handoff.
[Latency tables, metric definitions, limitations and reproduction](BENCHMARKS.md).

## Quick start

Prerequisites: Docker Engine/Desktop with **Compose v2**, Python **3.11+**, and network access
for images/build dependencies. Run from the repository root; host Java/Node are unnecessary
for the container build.

```sh
python scripts/init-env.py
docker compose up --build -d
python scripts/verify_stack_ready.py
python scripts/demo.py
```

Use `python3` if that is your Python 3 command. The initializer generates secrets and refuses
to overwrite an existing `.env`. Open the [console](http://localhost:3000), create an account
and project, then launch the example workflow. Alternatively, `demo.py` prints credentials
for its isolated demo project; use those to inspect its execution.

| Local endpoint | Purpose |
|---|---|
| [localhost:3000](http://localhost:3000) | Execution console |
| [localhost:8080/actuator/health](http://localhost:8080/actuator/health) | API health |
| [localhost:8080/swagger-ui/index.html](http://localhost:8080/swagger-ui/index.html) | API schema and interactive documentation |

```sh
docker compose down       # stop; preserve database and Kafka volumes
# docker compose down -v  # destructive: also erase stored state
```

[Development, environment variables, Python demos and troubleshooting](LOCAL_DEVELOPMENT.md).

## SDKs

Handlers register arbitrary validated task types. They receive input, direct parent outputs,
and a stable **task-run effect key**. Use that key with an external provider's idempotency
API or an application transaction; engine fencing cannot roll back a payment or email.

Python application client (install `pip install ./sdk/python`):

```python
import os
from dagrion import Client

client = Client('http://localhost:8080', api_key=os.environ['DAGRION_API_KEY'])
run_id = client.submit(project_id, version_id, {'orderId': 'order-42'},
                       idempotency_key='order-42-fulfillment')
print(client.status(run_id))
```

`project_id` and `version_id` identify resources you created. Java applications use
`DagrionClient`; Java workers register `Worker.Handler`, and Python workers use
`@worker.handler(...)`. [Complete SDK examples and network requirements](docs/SDK.md) ·
[REST API](docs/API.md). Default Kafka is reachable inside Compose, not from the host.

## Observability and validation

```sh
python scripts/init-observability.py
docker compose --profile observability up --build -d
python scripts/verify_stack_ready.py --observability
```

Prometheus, Grafana, partial OpenTelemetry tracing and structured logs are configured.
Metrics are retained-history database gauges; they are not per-process counters or a
last-minute latency window. [Metrics, credentials and tracing limits](OBSERVABILITY.md).

```sh
./gradlew :backend:test :backend:integrationTest :sdk:java:test :backend:bootJar :workers:java:bootJar
PYTHONPATH=sdk/python/src python -m unittest discover -s sdk/python/tests -v
PYTHONPATH=scripts python -m unittest discover -s scripts/tests -v
npm ci --prefix dashboard
npm test --prefix dashboard
npm run build --prefix dashboard
python scripts/failure-injection.py  # requires a healthy disposable stack
```

Integration tests use real PostgreSQL through Testcontainers. CI also builds packages,
starts Compose and exercises failures and pipeline demos. [Verification provenance and
release gates](VERIFICATION.md) distinguishes owner-verified baseline checks from this pass.

## Repository map

| Path | Responsibility |
|---|---|
| `backend/` | API, durable state machine, scheduler, outbox, result consumer, migrations/tests |
| `sdk/java/`, `sdk/python/` | Application clients and generic worker protocols |
| `workers/` | Java order example and Python data/video examples |
| `dashboard/` | React execution console; no seed/fabricated operational data |
| `scripts/` | Setup, readiness, demos, failure injection, load and query-plan tools |
| `infra/` | Kafka provisioning, benchmark override and observability configuration |
| `.github/workflows/` | Correctness CI and manually triggered benchmark matrices |

## Deliberate limits

Single-broker Kafka and one PostgreSQL server in Compose are a development topology, not
high availability. Workflow result/cancellation transitions serialize on a workflow lock;
worker claim/commit and lease maintenance are sequential paths; six task partitions limit
consumer assignment. Cancellation is cooperative, results buffer in worker memory, and
history needs retention/rollups at larger scale. Authentication is suitable for a local
portfolio demonstration, not a complete multi-tenant security platform.

[Security and deployment boundaries](SECURITY.md) · [Interview guide](INTERVIEW_GUIDE.md) ·
[Three evidence-backed resume bullets](docs/RESUME.md).
