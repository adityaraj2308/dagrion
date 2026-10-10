# REST API reference

OpenAPI is generated at `/v3/api-docs`; Swagger UI is at `/swagger-ui/index.html`. Request examples below use JSON. Successful creation returns `{ "id": "UUID" }` except authentication/API keys. `GET` listings are arrays. Timestamps are UTC instants. State is not directly writable through the API.

| Method / path (prefix `/api`) | Body / behavior |
|---|---|
| POST `/auth/register` | `{email,password}`; creates user and returns `{token}` |
| POST `/auth/login` | `{email,password}`; returns one-hour JWT |
| GET / POST `/projects` | list owned/scoped projects / `{name}` |
| GET / POST `/projects/{p}/keys` | owner only; list metadata / `{name}`, returns `{id,key}` once |
| DELETE `/projects/{p}/keys/{id}` | owner-only revocation |
| GET / POST `/projects/{p}/definitions` | list / `{name}` |
| GET / POST `/definitions/{id}/versions` | list / `{tasks:[...]}`; publish immutable version |
| GET `/versions/{id}` | task definitions and dependencies |
| GET / POST `/projects/{p}/runs` | latest 100, optional `offset` / `{versionId,input}` + `Idempotency-Key` |
| GET `/runs/{id}` | workflow, input, tasks, outputs, dependency edges |
| GET `/tasks/{id}/attempts` | attempts with worker, times, status, output, error |
| POST `/runs/{id}/cancel` | logical workflow cancellation |
| GET `/projects/{p}/dead-letters` | latest 100 dead-lettered tasks (exhausted or non-retryable) |
| GET `/workers` | user JWT only; fleet capability/heartbeat metadata |

A version task: `{ "key":"Payment", "type":"ProcessPayment", "dependsOn":[], "retry":{"maxAttempts":4,"initialDelay":1000,"multiplier":2,"maxDelay":10000}, "timeoutSeconds":180 }`. Retry delays are milliseconds; timeout is seconds. Names are limited to 120 characters; task keys/types use letters, digits, `_`, `-` and are 1–80 characters.

Internal routes require `X-Worker-Secret` (not a user JWT/API key):

| Method / path | Request |
|---|---|
| POST `/internal/workers/register` | `{workerId,supportedTypes:["ProcessPayment",...],sessionId}` |
| POST `/internal/workers/{workerId}/heartbeat` | `{sessionId}` |
| POST `/internal/workers/claim` | `{attemptId,workerId,sessionId}` → `{accepted:boolean}` |
| POST `/internal/workers/renew` | `{attemptId,workerId,sessionId}` → `{accepted:boolean}` |
| POST `/internal/workers/{workerId}/offline` | `{sessionId}` |

Workers publish results to Kafka, not an unauthenticated result HTTP endpoint. Shared credential and broker access form a trusted execution boundary. Worker records do not scope tasks to tenant-specific execution pools.

Status codes: 400 invalid request, 401 invalid/missing authentication, 403 wrong credential category, 404 missing/inaccessible project resource, 409 uniqueness/idempotency conflict, 429 rate limited. Unexpected errors return generic text and are logged server-side without exposing a stack trace in the response.

## Execution options and additional routes

Optional task/start fields and current workflow management routes:

- Version task: `priority` (-100..100), `delayMs` (0..86,400,000), retry `jitter` (0..1, default .2). Delay begins when the scheduler recognizes satisfied dependencies.
- Start body: `scheduledAt` (ISO UTC instant), `timeoutSeconds` (1..604,800, default 3,600), `maxConcurrency` (1..1,000, default 16). These explicit options bind the idempotency digest.
- `POST /runs/{id}/retry` + `Idempotency-Key`: replay failed/cancelled workflow as a new run with lineage. Entire workflow re-executes; original attempts remain terminal.
- `GET /projects/{p}/metrics`: project counts and retained-history scheduling/queue/execution percentiles in seconds. `<stage>_0.5`, `<stage>_0.95`, `<stage>_0.99` are nullable when no sample exists; `<stage>_samples` and `<stage>_negative_samples` expose coverage/anomalies. Negative historical intervals are preserved. Consumers must not interpret null as zero.
- `GET /projects/{p}/schedules`: interval schedules.
- `POST /projects/{p}/schedules`: `{versionId,input,intervalSeconds,firstFireAt}`; interval 10..31,536,000 seconds. Missed fires coalesce. Scheduled occurrences use default concurrency/deadline settings.
- `DELETE /projects/{p}/schedules/{id}`: disable future fires; already-created runs continue.

Worker protocol v2 **requires** `sessionId` on registration, heartbeat, claim, renew, offline and result. Registration accepts `{workerId,supportedTypes,sessionId}` and returns that session plus protocol/lease metadata. Claims/renewals use `{attemptId,workerId,sessionId}`. Heartbeat/offline body is `{sessionId}`. A live worker ID owned by another session returns 409.

`POST /internal/workers/receipt` accepts claim ownership fields and returns `{terminal,accepted,status}`. `accepted` means the attempt result was applied to PostgreSQL, not merely published to Kafka. `terminal:true,accepted:false` also covers cancellation, timeout and unknown ownership; release pending output rather than republishing indefinitely. Workers must retain/renew pending results until receipt or rejected ownership. Optional result `retryable:false` dead-letters without further handler attempts.

Start/replay keys are 1–200 visible ASCII characters. `schedule:` and `replay:` are reserved at the user start route. Missing v2 session fields are not silently accepted. See [SDK examples](SDK.md) and [delivery semantics](../DELIVERY_SEMANTICS.md) for the v2 protocol. All internal paths in the table also have the `/api` prefix.
