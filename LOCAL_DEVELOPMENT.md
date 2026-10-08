# Local development and upgrade

Requirements: Docker/Compose v2, Python 3.11+, Java 21/Gradle 8.14 for host Java builds, Node 22+ for frontend builds. `./gradlew` is the existing source bootstrap with published checksum verification. The Python SDK can be installed with `pip install ./sdk/python`.

## Start

```sh
python3 scripts/init-env.py
python3 scripts/init-observability.py
docker compose --profile python --profile observability up --build -d
python3 scripts/demo.py
python3 scripts/demo-pipelines.py ml
python3 scripts/demo-pipelines.py video
```

Existing Pass 1 `.env` and volumes are retained. Skip `init-env.py` when `.env` exists; it intentionally refuses overwrites. `init-observability.py` appends only missing observability secrets and creates a local Prometheus credential file. Keep `.runtime` private to your machine. No generated secret is committed.

Stop the old worker binaries before upgrade; all worker/backend processes must speak protocol v2. Flyway applies V2 without rewriting V1. Existing active runs receive a default one-hour deadline from upgrade; historical execution usage is populated from started attempts. Existing worker sessions are replaced after becoming offline/stale. The database does not magically make an in-flight old worker safe; old external effects still need idempotency.

## Multiple schedulers

```sh
docker compose up -d --scale scheduler=3
```

Scheduler has no fixed container name or host port, so scaling is supported. All replicas use the same due queue and transaction locks. Do not scale services with fixed `WORKER_ID`; use `load-worker` or supply unique IDs for a real fleet.

## Build and test

```sh
./gradlew :backend:test :sdk:java:test :backend:integrationTest :backend:bootJar :workers:java:bootJar
PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v
python3 -m pip wheel --no-deps ./sdk/python -w dist
npm ci --prefix dashboard
npm run build --prefix dashboard
python3 scripts/failure-injection.py
```

Integration tests require Docker and intentionally fail setup rather than silently skip. Frontend dev: `cd dashboard && npm run dev` (proxy to localhost:8080). SDK tests use controlled transports; the failure suite exercises live Kafka/PostgreSQL.

## Rate limits and load

Default per-instance limits: auth 20/minute per source IP; other requests 1,200/minute. `API_RATE_PER_MINUTE` changes the latter. Nginx clients share its source address at the backend in local Compose. Production should place authenticated limits at a trusted edge; do not blindly trust forwarded headers.

`infra/compose.load.yml` is an explicit local benchmark override (1,000,000/minute). The harness applies it while measuring and restores the normal backend afterward. This is not a recommended public production setting. It also stops the default two workers so the requested worker count is controlled.

## Troubleshooting

- Worker ID conflict: another session is live. Choose a unique ID or wait until the dead process is stale.
- Result pending: broker delivery is not DB acknowledgment. Inspect consumer, quarantine count, lease and absolute deadline.
- DISPATCHED with execution_count 0: no worker claimed it. Check capabilities, topics, group assignment and registration; budget remains intact until workflow deadline.
- READY waits: delay or concurrency capacity. Inspect available_at and active task count.
- No scheduler work: inspect `schedule_queue` due_at and workflow deadline; idle entries should be in the future.
- Retry storm: inspect failure class, jitter, attempt budgets and downstream health. No circuit breaker is included.
- Metrics zero: wait for a snapshot or create work. No fabricated seed metrics are displayed.

Run `docker compose logs --tail=200 backend scheduler worker worker-2 python-worker` for diagnostics. `docker compose down` preserves state; `docker compose down -v` deletes it.

## Fresh-runner CI and readiness

CI pins Java 21, Gradle 8.14, Node 22 and Python 3.12 on Ubuntu. The integration test task requires a working Docker daemon; it is neither skipped nor allowed to fail. Testcontainers allocates PostgreSQL ports dynamically, uses a three-minute startup deadline and its normal cleanup. Tests are serialized at the JUnit/fork level; scheduler races explicitly create concurrent threads. Each scenario clears users, workers, outbox and rejected results. The wide-claim fixture extends leases before result contention so wall-clock CI speed is not confused with expiration logic; separate tests deliberately expire leases.

Core API and scheduler containers use a dependency-free Java HTTP health probe. PostgreSQL and Kafka retain native readiness checks; workers wait for backend health. `scripts/verify_stack_ready.py` additionally requires live registrations/heartbeats for both Java workers and a responding frontend. `--observability` probes Prometheus, Grafana, Tempo and the collector through loopback-only endpoints, without assuming shells/curl exist in distroless images. The Python pipeline demos verify Python registration, delivery and completion after startup. Container health alone is not proof of scheduler progress; fault tests exercise that separately.

The observability profile requires `scripts/init-observability.py`. Grafana reads its generated secret from a mounted file instead of falling back to a blank/default admin password. Secret files are under a private ignored directory. These local mounts and plaintext inter-container transports are development conveniences, not production secret distribution.

CI uploads JUnit reports and Compose diagnostics even after failure and bounds builds, fault injection and cleanup. A failed startup includes `compose ps -a` and service logs. Run from the repository root; no environment-specific absolute paths are required.
