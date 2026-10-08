# Dagrion — Pass 2, pre-CI hardening

A Java 21 / Spring Boot platform for durable, versioned DAG execution. PostgreSQL owns state, task leases, attempt fencing, scheduling, idempotency and an outbox. Kafka transports actual dispatches and results. Generic Java and Python workers register application handlers; React exposes workflows and attempts.

**At-least-once execution. External effects require idempotency. No exactly-once claim.**

This extends the delivered Pass 1 repository. Flyway V1 is unchanged; V2 upgrades existing databases. The e-commerce example and all original tests remain. See `VERIFICATION.md` for actual execution evidence; supplied distributed tests and benchmark scripts are not claims of successful runs.

## Quick start

```sh
python3 scripts/init-env.py         # only on a fresh checkout; preserves an existing .env
python3 scripts/init-observability.py
docker compose --profile python --profile observability up --build -d
python3 scripts/verify_stack_ready.py --observability
```

For an existing Pass 1 installation: retain `.env` and volumes, stop old workers, rebuild **all** services together. Pass 2 workers use protocol version 2 with a session ID. Pass 1 user APIs remain compatible; old workers must be upgraded rather than mixed into the new fleet.

- Dashboard: http://localhost:3000 — register, create a project, launch the order workflow.
- Backend health: http://localhost:8080/actuator/health
- OpenAPI: http://localhost:8080/swagger-ui/index.html
- Grafana: http://localhost:3001 — username `admin`, password from local `.env`.
- Prometheus: http://localhost:9090 — local-only development observability.

Omit profiles for the core PostgreSQL/Kafka/backend/scheduler/Java-worker/dashboard stack. No Redis is required. Two Java workers are included by default.

```sh
python3 scripts/demo.py                 # order workflow; deliberate first-attempt payment failure
python3 scripts/demo-pipelines.py ml    # Python data/index pipeline
python3 scripts/demo-pipelines.py video # Python video orchestration simulation
```

The data pipeline validates and normalizes documents, computes deterministic hashing vectors, writes a transactionally deduplicated SQLite index, evaluates it, and publishes metadata. It is a small reproducible data-processing example, not a pretrained embedding model. Video and e-commerce handlers explicitly simulate external services. Replace handlers with actual integrations through the SDKs.

## Pass 2 additions

- Indexed, durable due-work queue; bounded multi-scheduler draining with `SKIP LOCKED`.
- Batched dependency eligibility and dependency-output retrieval; priority within a workflow.
- Shared workflow locks for sibling claims/renewals; exclusive locks for fan-in, cancellation and dispatch capacity.
- Unique process sessions, attempt fencing, offline detection, absolute execution/workflow deadlines.
- Infrastructure redispatch without spending application execution attempts.
- Worker result receipt protocol: leases/capacity remain held until PostgreSQL acknowledges a terminal attempt, not merely a Kafka producer acknowledgment.
- Capped exponential retry with configurable jitter, retryable/non-retryable errors, dead letters and explicit workflow replay.
- Delayed tasks, future starts, fixed-interval workflow schedules, per-workflow concurrency limits.
- Generic Java/Python handler SDKs, Java application client, Python application client.
- Malformed-result quarantine; bounded-label Prometheus metrics, provisioned Grafana and OpenTelemetry collector/Tempo.
- Metrics dashboard, schedule controls, worker sessions, input/output inspection, duration/error/retry history.
- Concurrency, fault and load tooling; no fabricated distributed results or benchmark numbers.

## Semantics at a glance

| Concern | Contract |
|---|---|
| Workflow start | Project-scoped idempotency key; same canonical request returns same run; changed request gets 409 |
| Dispatch | PostgreSQL transaction records attempt + outbox; broker duplicates are expected |
| Claim | Current attempt + live registered session + supported type + unexpired lease; one winner |
| Completion | Current attempt/session + active workflow + unexpired lease/deadline; duplicates/stale results cannot overwrite state |
| Recovery | Unclaimed dispatch reuses its attempt; abandoned claimed execution gets a new attempt after backoff |
| Effects | Use the stable task-run key at the external provider/transaction; attempt IDs change on retry |
| Cancellation | Logical cancellation fences claims/results; cannot undo an external effect |
| Manual retry | New workflow with lineage, new task keys, intact old history; successful effects may repeat |

## Testing and profiling

```sh
./gradlew :backend:test :sdk:java:test :backend:integrationTest :backend:bootJar :workers:java:bootJar
PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v
npm ci --prefix dashboard
npm run build --prefix dashboard
python3 scripts/failure-injection.py
bash scripts/profile-scheduler.sh
bash scripts/load-matrix.sh
```

The fault suite requires Docker and a running local stack. The load matrix submits 10,000 workflows × 10 tasks for 1, 5 and 20 workers **per configuration**. It is intentionally expensive; run a smaller smoke workload first. It temporarily raises only the local benchmark backend's rate limit and restores it afterward. See `BENCHMARKS.md`.

## Documentation

- `ARCHITECTURE.md`: transactions, queue, lock ordering, old/new scheduler, limitations.
- `FAILURE_MODEL.md`, `DELIVERY_SEMANTICS.md`: failure windows and ownership protocol.
- `docs/SDK.md`, `docs/API.md`: application/worker APIs and runnable examples.
- `OBSERVABILITY.md`, `BENCHMARKS.md`: collection, overhead, measurement procedures.
- `LOCAL_DEVELOPMENT.md`, `INTERVIEW_GUIDE.md`: operations and design reasoning.

## Remaining limitations

This is stronger development infrastructure, not an audited production service. Local Kafka has one broker, plaintext transport and no ACLs. Workers share a trusted fleet credential. Registration is open; projects have one owner, no teams/RBAC/reset/refresh-token flow. Fleet metadata is visible to authenticated users. Production needs TLS, secret rotation, broker ACLs, authorization policy and backups.

Fixed-interval schedules coalesce missed intervals; no cron/timezone/DST scheduler. Concurrency limits are per workflow, not distributed per project. Priority is within a workflow, not global preemption. DAGs are static; no dynamic mapping/signals/compensation. Manual retry replays the whole workflow. Metrics scan retained history and need retention/preaggregation at large scale. Result progression still serializes each workflow for correctness. Worker SDKs use cooperative cancellation and bounded thread pools; Python cannot forcibly stop an arbitrary handler thread. SQLite examples require a shared durable volume and are not a production distributed database.

Stop containers while preserving state: `docker compose down`. Delete demo state deliberately: `docker compose down -v`.
