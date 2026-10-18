# Local development

## Prerequisites and clean start

Use Docker Engine/Desktop with Compose v2 and Python 3.11+. Allow enough Docker resources for
PostgreSQL, Kafka, API, scheduler and two workers. Image/Gradle/npm registry access is needed.
For host development install Java 21, Gradle 8.14 (or the checked source bootstrap), and Node 22.

```sh
python scripts/init-env.py
docker compose -f compose.yml -f compose.local-mail.yml up --build -d
python scripts/verify_stack_ready.py
```

The initialization script refuses to overwrite `.env`. Flyway creates a fresh schema and applies
forward migrations on existing databases. Back up data before upgrading; do not modify applied
migration files. V4 adds account sessions/tokens/provider identities and archive metadata;
V5 prevents new work in archived projects. Existing accounts remain unverified until they verify
email, and old JWTs require login again. Drain writers before a schema upgrade.

| URL | Purpose |
|---|---|
| http://localhost:3000 | Dashboard |
| http://localhost:8080/actuator/health | API readiness |
| http://localhost:8080/swagger-ui/index.html | OpenAPI UI |
| http://localhost:9090 | Optional Prometheus |
| http://localhost:3001 | Optional Grafana |

Register your own account, open http://localhost:8025, and follow its verification link. No account, project or run is created by startup/readiness. Default
workers register their capability `Sha256Text` but are only visible to a user after executing
that user's work. A worker registration is infrastructure metadata, not account content.

## Configuration

The root `.env.example` documents available variables. Use `init-env.py` for random required
secrets, then append optional settings. Never copy blank required secret values over generated
ones. OAuth is optional; email is required for password registration and verification; [authentication](docs/AUTHENTICATION.md) documents setup.
Compose passes provider and limit settings to the backend. On HTTPS deployments also pass
`SERVER_SERVLET_SESSION_COOKIE_SECURE=true` and configure the public origin.

Kafka and PostgreSQL are not host-published. Host SDK workers must use a deliberately configured
reachable broker listener or run in the Compose network; merely changing localhost to a host
port does not fix Kafka's advertised listeners. Set `TASK_TYPES` to space-separated handler names
for topic provisioning and recreate `kafka-init` when adding types. Keep topic naming consistent
with `dagrion.tasks.<type>`.

```sh
docker compose --profile python up --build -d
python scripts/init-observability.py
docker compose --profile observability up -d
python scripts/verify_stack_ready.py --observability
```

Python workers implement the same real text hash contract. They do not create workflows.
[Observability](OBSERVABILITY.md) explains separate scrape/Grafana secrets.

## Host checks

```sh
./gradlew :backend:test :backend:integrationTest :sdk:java:test
./gradlew :backend:bootJar :workers:java:bootJar :workers:java:verificationJar
cd dashboard
npm ci
npm test
npm run build
cd ..
PYTHONPATH=sdk/python/src python -m unittest discover -s sdk/python/tests -v
PYTHONPATH=scripts python -m unittest discover -s scripts/tests -v
python -m pip wheel --no-deps ./sdk/python -w .artifacts/wheels
python -m compileall -q sdk/python/src workers/python scripts
```

On PowerShell set `$env:PYTHONPATH='scripts'` (or `sdk/python/src`) before invoking unittest.
The bootstrap is a POSIX script; Windows users can use WSL or installed Gradle 8.14. Docker
must be reachable by the JVM for Testcontainers. Diagnose the actual Docker API/client error
before applying a platform-specific override; no global Windows workaround is required here.

## Explicit fault and benchmark fixtures

Use a disposable stack. These commands replace normal workers with a separate verification
JAR containing fault/latency handlers. They create generated test accounts and workflows only
when explicitly invoked. They do not run during normal startup.

```sh
export COMPOSE_FILE=compose.yml:compose.verification.yml:compose.local-mail.yml
docker compose up --build -d
python scripts/verify_stack_ready.py
python scripts/verify-stack.py
python scripts/failure-injection.py
```

On Windows use `$env:COMPOSE_FILE='compose.yml;compose.verification.yml;compose.local-mail.yml'`. The fault suite stops
workers/restarts services and inspects database rows. Do not run against shared live data.
Use a separate database/Compose project from normal accounts. The verification account harness
requires optional verification disabled, or adapt it to an authenticated test account.

Benchmarks also need the verification overlay plus `infra/compose.load.yml`; see
[BENCHMARKS.md](BENCHMARKS.md). No numbers from this product pass have been measured.

## Shutdown and troubleshooting

`docker compose down` preserves volumes; `docker compose down -v` destroys them. Check
`docker compose ps` and service logs for readiness failures. An unassigned worker can be online
without receiving tasks: inspect task type, consumer group, partition count and lease claim.
After a provider configuration change recreate containers, not just the browser tab. Archived
projects reject new work; restore the project, then explicitly recreate any disabled schedules.

If verification-required login is rejected, request a verification email. If email is not
configured, ask the installation operator to configure it; there is no token logging bypass.

## Proxy and worker ownership

Normal users never need `WORKER_SECRET`. The installation operator runs the shared worker fleet
and advertises supported task types to users. SDK worker instructions are for operators; project
API keys are for application submissions and cannot register/claim worker tasks.

The Compose proxy network is 172.30.98.0/29. Only the frontend's exact address is trusted for
forwarded client IP and scheme. Nginx overwrites inbound forwarding headers. Standalone backend
processes trust no forwarder by default. See SECURITY.md before adding a load balancer, changing
the network or exposing HTTPS. Configure `PUBLIC_APP_URL` and secure OAuth cookies for HTTPS.

## Follow-up acceptance gates

On Java 21 with Gradle 8.14 and Docker available, run:

```sh
gradle --no-daemon build :backend:integrationTest :workers:java:verificationJar
```

`MigrationIntegrationTest` creates a disposable PostgreSQL container. It checks a completely
fresh V1–V5 migration sequence and an upgrade from V3 containing existing account/project/version
records. It never cleans your application database. Account/resource integration tests exercise
sessions, reset/verification tokens, project deletion, version archives and API keys against
PostgreSQL. Compilation alone does not satisfy these gates.

After normal stack readiness, use two newly registered accounts to check ownership boundaries
through both the dashboard and direct API requests. Verify project create/rename/archive/restore/
delete, immutable version publication and archives, real `Sha256Text` execution, outputs,
cancellation, one-time API-key display and revocation. Use the separate verification overlay and
failure-injection suite for retry/fencing/recovery scenarios; it is never normal application startup.
Complete the provider/mailbox checks in `docs/AUTHENTICATION.md` before public deployment.

## Local email verification (no bypass)

`compose.local-mail.yml` adds Mailpit and points only the API backend at its private SMTP port
1025. The inbox UI binds to `127.0.0.1:8025`; SMTP is not host-published. Use it only on a
trusted development machine. It captures actual SMTP messages; it does not mark accounts
verified automatically. Click the one-time link, confirm verification, then log in. Reset
links use the same transport. Restarting Mailpit discards captured messages; request a new link.
The optional local override must never be deployed publicly: inbox access exposes reset links.
See [Mailpit's Docker documentation](https://mailpit.axllent.org/docs/install/docker/).

For a real provider, omit the local-mail override and configure `.env` per
[authentication](docs/AUTHENTICATION.md). `PUBLIC_APP_URL` must be the browser-reachable origin
(without a trailing slash), locally `http://localhost:3000`; verification/reset links use its
`/#verify=...` and `/#reset=...` fragments. Do not print or commit these links.

For test workers and automated failure injection/benchmarks, compose all three files:

```sh
docker compose -f compose.yml -f compose.verification.yml -f compose.local-mail.yml up --build -d
python scripts/verify_stack_ready.py
python scripts/failure-injection.py
```

The test-only fixture registers a random account, reads its delivered message through the
local Mailpit API, verifies it through Dagrion, then logs in. It never bypasses verification
or logs the link. `DAGRION_TEST_MAILPIT_URL` defaults to `http://127.0.0.1:8025`. Normal startup
and readiness never create accounts or workflows. Use the same Compose file set for shutdown:

```sh
docker compose -f compose.yml -f compose.verification.yml -f compose.local-mail.yml down
```

V7 adds a publication-number high-water mark, initialized from existing versions. Unused
version deletion does not recycle numbers. Existing immutable versions/run history are retained.
