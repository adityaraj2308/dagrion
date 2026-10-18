# Dagrion

**Durable workflow orchestration with PostgreSQL authority, Kafka transport, and Java/Python workers.**

Dagrion executes dependency graphs across workers while keeping scheduling, ownership, retries,
and recovery in a transactional record. It is an advanced distributed-systems engineering
project: a useful control plane with explicit failure semantics, not a claim of enterprise
production readiness.

A fresh installation contains no users, projects, definitions or runs. Register your own account,
create a project, publish an immutable version, select task types supported by the operator-managed fleet and submit input.

## Architecture

```mermaid
flowchart TD
  UI["React dashboard"] --> API["Spring Boot API"]
  Clients["Application clients"] --> API
  API --> DB["PostgreSQL: state and outbox"]
  Scheduler["Due-work scheduler"] <--> DB
  DB --> Publisher["Outbox publisher"]
  Publisher --> Kafka["Kafka task topics"]
  Kafka --> Workers["Java / Python workers"]
  Workers -->|"claim, renew, receipt"| API
  Workers --> Results["Kafka results"]
  Results --> Consumer["Result consumer"]
  Consumer --> DB
```

Java 21 / Spring Boot 3.5, PostgreSQL 16, Kafka 3.9, React 19 / TypeScript, Flyway and Docker
Compose. Prometheus, Grafana and OpenTelemetry configuration is included.

## Guarantees and execution lifecycle

- A workflow submission atomically commits its run, tasks, idempotency record and due-queue entry.
- Dependency success, due times, priority and concurrency bounds determine eligibility.
- Dispatch atomically commits an attempt and transactional outbox record. Kafka acknowledgement
  and the database sent marker cannot be one transaction; duplicates are expected.
- Workers must claim the current attempt in PostgreSQL before execution. Sessions, leases and
  attempt identity fence stale claims/results. Heartbeats describe worker liveness.
- Accepted results commit task state and wakeups before the result record is acknowledged.
- Retryable failures use bounded exponential backoff and downward jitter. Executions consume the
  retry budget; unclaimed infrastructure redispatch does not. Exhaustion/non-retryable failures
  dead-letter the task and fail the run.
- Published versions are immutable. Archiving hides versions without breaking historical references.
- Cancellation fences database progress; it cannot undo effects already performed externally.

```mermaid
stateDiagram-v2
  [*] --> PENDING
  PENDING --> READY: dependencies and due time satisfied
  READY --> DISPATCHED: attempt plus outbox commit
  DISPATCHED --> RUNNING: current session claims
  RUNNING --> SUCCEEDED: result accepted
  RUNNING --> RETRY_WAIT: retryable failure or timeout
  RETRY_WAIT --> READY: backoff elapsed
  RUNNING --> DEAD_LETTERED: exhausted or non-retryable
```

This compact lifecycle omits intermediate FAILED/TIMED_OUT transitions and cancellation;
[architecture](ARCHITECTURE.md) records the complete transition table.

**At-least-once execution is not exactly-once external effects.** Handlers must deduplicate by
stable task-run effect key in the destination transaction/provider. Replay creates new effect
keys. PostgreSQL is the consistency boundary; there is no transaction spanning the database,
Kafka and arbitrary application side effects. See [delivery semantics](DELIVERY_SEMANTICS.md)
and [failure model](FAILURE_MODEL.md).

## Local start

Prerequisites: Docker Engine/Desktop with Compose v2, Python 3.11+, and available image/build
registry access. Java 21, Gradle 8.14 and Node 22 are needed only for host builds.

```sh
python scripts/init-env.py
docker compose -f compose.yml -f compose.local-mail.yml up --build -d
python scripts/verify_stack_ready.py
```

Open **http://localhost:3000**, register, and open the verification email at **http://localhost:8025**.
The local SMTP catcher receives real verification messages; it is not included in production. The API is at **http://localhost:8080**;
Swagger at **http://localhost:8080/swagger-ui/index.html**. No credentials or workflows are
preloaded. Workers are operator-managed infrastructure; user accounts never receive the global worker secret. The supplied workers implement `Sha256Text` on user-provided text; replace/add
handlers through either SDK. Kafka and PostgreSQL remain on the private Compose network.

```sh
docker compose down       # preserves volumes
```

Never use `down -v` on data you intend to retain. See [local development](LOCAL_DEVELOPMENT.md)
for optional profiles, migrations, verification stacks and troubleshooting.

## Accounts and configuration

Password accounts must verify email before logging in or using any project resources.
Signup issues no session. Use the local Mailpit override above for development; production
requires a configured transactional email provider. Without email configuration the stack still
starts, but password signup/reset are unavailable. There is no bypass or console-token fallback.

- Google: `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`.
- GitHub: `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`.
- Email: `EMAIL_PROVIDER=resend` or `brevo`, `EMAIL_API_KEY`, `EMAIL_FROM`; or `smtp` with the SMTP variables in `.env.example`.
- `PUBLIC_APP_URL` is the browser origin, with no trailing slash. Provider callbacks are
  `/api/auth/oauth2/callback/google` and `/api/auth/oauth2/callback/github` on that origin.

Unconfigured provider buttons are disabled. Settings provide password changes, session
revocation and account deletion. Reset/verification links are expiring, one-time hashed tokens;
password reset revokes all sessions; password change retains the current session and revokes all others. Provider login requires verified email; linking to
an existing email/password account requires that account to be verified first.

[Authentication setup](docs/AUTHENTICATION.md) includes callback registration and linking policy.
[Security](SECURITY.md) documents trust boundaries, limits, networking and remaining risks.

## Integration

Use a project API key (`X-API-Key`) for server applications. The secret is displayed once and
stored only as a SHA-256 hash. Revocation is immediate for subsequent requests. Never embed it
in browser application code. Start requests require a stable `Idempotency-Key` header; reuse
that key and identical request after an ambiguous response.

```python
import os
from dagrion import Client
client = Client('http://localhost:8080', api_key=os.environ['DAGRION_API_KEY'])
run = client.submit(project_id, version_id, input_payload,
                    idempotency_key=submission_key)
print(client.status(run))
```

See [API reference](docs/API.md) for definition/version/start/status/cancel routes and
[worker integration](docs/SDK.md) for registration, capabilities, payloads, heartbeat/lease
maintenance, outputs, retry classification and idempotency. Swagger separates integration
and internal-worker groups. A user/API key cannot use trusted worker endpoints.

## Measured local scaling

Owner-supplied validated workload: **1,000 workflows × 10 tasks = 10,000 tasks per cell**.

| Workers | Tasks/s | Relative to one worker | Workflows succeeded |
|---:|---:|---:|---:|
| 1 | 10.30 | 1.00× | 1,000 / 1,000 |
| 5 | 24.00 | 2.33× | 1,000 / 1,000 |
| 20 | 58.94 | 5.72× | 1,000 / 1,000 |

Final cells had zero workflow failures, submission errors, negative scheduling samples and
invalid timestamp ordering. The final 20-worker run used the completion-clock ordering fix.
These are local measurements from before this account/product pass, not newly executed results
or a throughput promise for this candidate. Scaling is positive and sublinear; coordination,
DB/Kafka work, partition assignment and worker overhead remain constraints.

[BENCHMARKS.md](BENCHMARKS.md) preserves exact latency distributions, timing definitions,
instrumentation history, environment caveats and reproduction commands. No new performance
number is claimed for this pass.

## Observability and verification

The dashboard shows project-scoped run/task history, attempts, retries, dead letters and latency
aggregates. Operator Prometheus requires a separate metrics token. Optional Grafana and OTel
profiles are documented in [OBSERVABILITY.md](OBSERVABILITY.md).

```sh
./gradlew :backend:test :backend:integrationTest :sdk:java:test
./gradlew :backend:bootJar :workers:java:bootJar
cd dashboard
npm ci
npm test
npm run build
cd ..
PYTHONPATH=sdk/python/src python -m unittest discover -s sdk/python/tests -v
PYTHONPATH=scripts python -m unittest discover -s scripts/tests -v
```

Integration tests use real PostgreSQL/Testcontainers. Distributed fault tests require the
**explicit verification overlay**, whose fault handlers are excluded from the normal worker
artifact. [VERIFICATION.md](VERIFICATION.md) and [FINAL_REPORT.md](FINAL_REPORT.md) distinguish
executed checks from outstanding gates.

## Repository map

| Path | Responsibility |
|---|---|
| `backend/` | APIs, account security, scheduling, leases, result acceptance, Flyway, tests |
| `sdk/java`, `sdk/python` | Application clients and worker protocol implementations |
| `workers/` | Real text-processing workers; separately packaged verification fixtures |
| `dashboard/` | React execution console and account/project management |
| `scripts/` | Setup/readiness, explicit test fixtures, failure injection, benchmark tools |
| `infra/` | Health checks, topic provisioning, observability and load overlay |
| `docs/` | Integration, authentication, resume material and verification provenance |

## Trade-offs

The shared worker fleet is trusted infrastructure, not tenant-sandboxed execution. Users own
projects; arbitrary untrusted worker code must not receive fleet secrets or Kafka access.
Compose is a single database/broker topology without HA claims. Per-workflow locks serialize
fan-in and cancellation. Limits are bounded safeguards, not a distributed quota service.
Expired account records need operational retention; sessions use one-hour JWTs with database
revocation checks. Email/OAuth require provider setup and live acceptance testing.

[Interview guide](INTERVIEW_GUIDE.md) explains the choices and scaling paths;
[resume bullets](docs/RESUME.md) use only supplied benchmark evidence.

## Screenshots

Capture the actual configured application after the runtime verification gates pass. Do not
substitute static mockups for running-product screenshots. No full-stack screenshots are claimed
by this pass.

### Final console and deployment

The console uses route-scoped resource views, stable polling, immutable version inspection and
one-time API-key disclosure. Account Settings is independent of project selection. Signup stores
full names; passwords require at least 10 characters and at most 72 UTF-8 bytes. Permanent deletion
requires typing `DELETE`. No accounts or workflows are preloaded.

See [deployment operations](docs/DEPLOYMENT.md), [API contracts](docs/API.md) and
[final verification evidence](FINAL_REPORT.md). Local runtime evidence supplied by the maintainer
is distinguished from checks executed for the final source; no CI badge or new benchmark is claimed.
