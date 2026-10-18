# API reference

OpenAPI is available at `/v3/api-docs/integration` and `/v3/api-docs/internal-workers`;
Swagger UI at `/swagger-ui/index.html` (backend port 8080). Prefix the routes below with `/api`.
Use user `Authorization: Bearer <token>` or project `X-API-Key` as appropriate. Creation normally
returns `{id}`; key creation returns `{id,key}` once. Lists are JSON arrays. No arbitrary task
state update endpoint exists.

## Accounts

| Method / route | Contract |
|---|---|
| GET `/auth/configuration` | Provider/email availability and verification requirement |
| POST `/auth/register` | `{fullName,email,password}` → session token or verification message |
| POST `/auth/login` | `{email,password}` → one-hour revocable `{token}` |
| POST `/auth/forgot-password` | `{email}` → non-enumerating message; requires email provider |
| POST `/auth/reset-password` | `{token,password}`; consumes token, revokes sessions |
| POST `/auth/resend-verification` | `{email}` → generic message |
| POST `/auth/verify-email` | `{token}`; one-time verification |
| GET `/auth/me` | Current account metadata; user authentication required |
| POST `/auth/change-password` | `{currentPassword,password}`; keeps current session, revokes others; rejects an unchanged password |
| POST `/auth/logout` / `/auth/logout-all` | Current/all sessions revoked |
| DELETE `/account` | `{confirmation:"DELETE"}`; refuses active workflows |

Provider redirects are browser-only endpoints under `/auth/oauth2/authorization/{provider}`.
See [authentication](AUTHENTICATION.md); account/session routes do not accept project API keys.

## Projects and execution

| Method / route | Body / behavior |
|---|---|
| GET / POST `/projects` | Owned/scoped projects / `{name}`; `includeArchived=true` includes hidden projects |
| PATCH `/projects/{p}` | Owner only: `{name,archived}`; archiving disables schedules |
| DELETE `/projects/{p}` | Owner only: `{confirmation:"DELETE"}`; active runs block deletion |
| GET / POST `/projects/{p}/keys` | Owner only: list metadata / `{name}` → secret once |
| DELETE `/projects/{p}/keys/{id}` | Owner-only immediate key revocation |
| GET / POST `/projects/{p}/definitions` | List / `{name}` |
| POST `/definitions/{id}/validate` | `{tasks:[...]}`; same DAG/business checks as publication |
| GET / POST `/definitions/{id}/versions` | List / publish; `includeArchived=true` opt-in |
| GET `/versions/{id}` | Immutable task rows and dependency edges |
| PATCH `/versions/{id}` | Owner only: `{archived}`; never mutates task definitions |
| GET / POST `/projects/{p}/runs` | 100 rows, optional `offset` / `{versionId,input,...}` plus `Idempotency-Key` |
| GET `/runs/{id}` | Run input/state, tasks/outputs and dependencies |
| GET `/tasks/{id}/attempts` | Attempt numbers, worker/session, timestamps, output/error/failure kind |
| POST `/runs/{id}/cancel` | Logical cancellation, no rollback of external effects |
| POST `/runs/{id}/retry` | Failed/cancelled runs only; new run/effect keys; `Idempotency-Key` required |
| GET `/projects/{p}/dead-letters` | Latest 100 dead-lettered tasks |
| GET `/projects/{p}/metrics` | Project-scoped retained-history counters/percentiles |
| GET `/workers` | User only: workers with attempts in that user's projects |
| GET / POST `/projects/{p}/schedules` | List / `{versionId,input,intervalSeconds,firstFireAt}` |
| DELETE `/projects/{p}/schedules/{id}` | Disable recurring schedule; existing runs continue |

A neutral task contract, authored deliberately by the integrator (never prefilled in the UI):

```json
{"tasks":[{"key":"Hash","type":"Sha256Text","dependsOn":[],"retry":{"maxAttempts":3,"initialDelay":1000,"multiplier":2,"maxDelay":10000},"timeoutSeconds":60}]}
```

Input is a JSON object matching your handlers, e.g. a caller-supplied `text` string for this type.
Start options: `scheduledAt` (UTC instant), `timeoutSeconds` (1–604800), `maxConcurrency` (1–1000).
Omitted defaults are now / 3600 / 16. Retry delays are milliseconds, task timeout seconds.
Keys/types match `[A-Za-z0-9_-]{1,80}`; resource names are at most 120 characters. DAG validation
rejects cycles, duplicate keys/dependencies, unknown parents and inconsistent retry bounds.
Deployment settings can lower size/task/concurrency/timeout ceilings.

Reuse the original submission key and request after an ambiguous timeout. Reusing it with a
changed request returns 409. `replay:` and `schedule:` are reserved namespaces. Archived versions
remain addressable by ID for reproducibility; hiding does not disable existing schedules. An
archived project blocks new work, while active runs continue.

## Internal worker contract

All routes below require `X-Worker-Secret`, not user/API-key credentials. Keep them on trusted
infrastructure; the normal dashboard does not register workers.

| POST route | Request / response |
|---|---|
| `/internal/workers/register` | `{workerId,supportedTypes,sessionId}` → session, lease seconds, protocol version |
| `/internal/workers/{workerId}/heartbeat` | `{sessionId}` |
| `/internal/workers/claim` | `{attemptId,workerId,sessionId}` → `{accepted}` |
| `/internal/workers/renew` | Same ownership tuple → `{accepted}` |
| `/internal/workers/receipt` | Ownership tuple → terminal/accepted/status observation |
| `/internal/workers/{workerId}/offline` | `{sessionId}` |

Task envelopes include attemptId, taskRunId, runId, taskKey, type, attempt, idempotencyKey, input
and direct dependency outputs. Workers publish results on `dagrion.results`; there is no public
HTTP endpoint accepting results. SDKs manage the protocol: see [SDK.md](SDK.md).

Errors use `{error}`: 400 validation, 401 authentication, 403 disallowed credential class,
404 unavailable/unowned resource, 409 conflict, 413 request size, 429 rate limit, 503 unavailable
email service. Ownership checks deliberately avoid disclosing another user's resource existence.

### Archived project mutations

Archived projects are read-only to user/API-key mutations. Creation of keys, definitions,
versions, runs and schedules returns HTTP 409 with a restore instruction before writing data.
Version archive, key revoke, schedule disable, cancellation and replay are also blocked until
restore. Historical reads remain available. Project restore and permanent deletion remain
owner-only exceptions (deletion still requires no active runs). Existing executions continue
through the unchanged engine/worker protocol. Restoring does not automatically enable schedules.
The application checks ownership first, then holds a shared project lock for the mutation
transaction; archive/restore uses an exclusive project lock. Existing V5 triggers remain intact.

### Profile and password policy

Registration requires `fullName`: trimmed, non-empty, at most 120 characters. The complete
Unicode name is stored. `GET /auth/me` includes nullable `full_name` for legacy/OAuth accounts;
`PATCH /auth/me` accepts `{fullName}` for the current authenticated account only. Profile changes
do not alter sessions or email identity. Password creation/reset/change requires at least
10 Unicode characters and at most 72 UTF-8 bytes; the server enforces the byte ceiling.
Permanent project/account deletion requires `{confirmation:"DELETE"}`; names/emails are no
longer accepted as confirmation. Ownership checks and active-run deletion guards remain.

## Release-fix account and resource rules

Password signup returns a check-email message, **not a bearer token**. Verification is mandatory
before login; legacy unverified bearer sessions and project API keys are rejected. Complete
`POST /api/auth/verify-email` with the one-time emailed token, then log in normally. Resend uses
`POST /api/auth/resend-verification` with `{ "email": "your-address" }`; responses are generic.
See [authentication configuration](AUTHENTICATION.md) for SMTP/provider setup.

| Endpoint | Body / effect |
|---|---|
| `PATCH /api/definitions/{id}` | `{ "name": "New name" }`; changes metadata only |
| `DELETE /api/definitions/{id}` | `{ "confirmation": "DELETE" }`; rejects definitions with any published versions |
| `DELETE /api/versions/{id}` | `{ "confirmation": "DELETE" }`; rejects references from runs or schedules, including disabled schedules |

These mutations check project access and require an active project. Conflicts return HTTP 409;
invalid permanent confirmation returns HTTP 400. No historical runs are cascaded away.
Version-list responses expose `can_delete` for presentation; the server rechecks under locks.
Publication numbers are never recycled. Editing published JSON means copying it to a new draft
and publishing a new version through the existing endpoint; no in-place JSON update exists.
