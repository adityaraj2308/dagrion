# Docker deployment and operations

Dagrion is a single-installation control plane with PostgreSQL durability, Kafka transport,
a backend/API, scheduler and operator-managed Java/Python workers. The dashboard's Nginx is
the public ingress. The supplied Compose deployment uses a single database/broker, not HA.
No worker autoscaling, tenant-code sandbox or managed cloud deployment is claimed.

## Local and single-host deployment

Prerequisites: Docker with Compose v2, Python 3.11+, registry access and sufficient disk for
PostgreSQL/Kafka volumes. Run from the repository root:

```sh
python scripts/init-env.py
docker compose -f compose.yml -f compose.local-mail.yml up --build -d
python scripts/verify_stack_ready.py
```

Skip initialization when `.env` already exists; the script refuses to overwrite secrets.
The local UI is http://localhost:3000 and backend health is on localhost:8080. PostgreSQL and
Kafka remain private. `docker compose down` retains volumes. Do not use `down -v` against data
that matters. Real fresh-volume acceptance of the preceding candidate was reported by the
maintainer, including V6. V7 and this release-fix candidate require the new runtime gate.

## Configuration

| Concern | Where to configure |
|---|---|
| Database | Compose private service by default. For hosted PostgreSQL override `DATABASE_URL` (JDBC URL), `DB_USER`, `DB_PASSWORD` on backend **and scheduler**; configure TLS with the database provider. |
| Kafka | Override `KAFKA_BOOTSTRAP` consistently for backend, scheduler and all workers when using a managed broker. Ensure advertised listeners are reachable from every process. The shipped local broker is plaintext/private; a public or authenticated hosted broker needs its provider-specific client settings and validation. |
| Application secrets | Generate independent high-entropy `JWT_SECRET`, `WORKER_SECRET`, `DB_PASSWORD`; keep them outside Git. All platform workers use the installation secret, never user-visible keys. |
| Public origin | Set `PUBLIC_APP_URL=https://your-domain` without a trailing slash. UI and API use one origin. |
| Google | Web OAuth client: `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`; callback `https://your-domain/api/auth/oauth2/callback/google`. |
| GitHub | OAuth App: `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`; callback `https://your-domain/api/auth/oauth2/callback/github`. |
| Email | `EMAIL_PROVIDER=resend` or `brevo`, `EMAIL_API_KEY`, `EMAIL_FROM`; verify sender domain/DNS with the provider. Verification is mandatory. Alternatively configure `EMAIL_PROVIDER=smtp` with the SMTP variables in `.env.example`, port 587 and STARTTLS. |
| Cookies | Set `SERVER_SERVLET_SESSION_COOKIE_SECURE=true` for HTTPS OAuth sessions. API bearer tokens remain in sessionStorage, not a refresh-cookie architecture. |
| Safeguards | `.env.example` lists auth/API rates, request/DAG/input limits, concurrency and timeout bounds. These are installation safeguards, not per-account quotas. |
| Metrics | Set a separate `METRICS_TOKEN` and use the existing observability setup; keep dashboards/scrape endpoints private. |

No production credential is shipped. OAuth may remain unconfigured. For local password accounts
use the Mailpit override above and read verification messages on localhost:8025. Production must
omit that override, configure real email delivery and verify sender DNS. Without delivery,
password signup is unavailable; existing verified accounts can still log in.
A public host must supply real domain, TLS, credentials, storage and backup operations.

## HTTPS and trusted ingress

Read [SECURITY.md](../SECURITY.md#trusted-forwarding-and-client-rate-limit-identity) before exposing
ports. The shipped UI binding is localhost-only and Nginx is HTTP for local development. For
public deployment, supply a site-specific Nginx TLS server configuration/certificate mount and
public port binding. Preserve the private dedicated proxy network and the exact trusted peer.
Nginx must replace client forwarding headers, not append untrusted chains. If TLS terminates
at a load balancer, configure its exact trusted addresses and firewall the direct Nginx path;
never broadly trust arbitrary X-Forwarded-For/Proto. Test spoofed headers and distinct client
rate buckets on the real ingress. No proxy/rate-limit implementation was changed in this pass.

PostgreSQL, Kafka, worker control and the raw API listener should not be Internet exposed.
Do not publish worker secrets through onboarding. Project API keys authorize application
submission; they do not authorize a user to operate the global worker fleet.

## Operations, scaling and upgrades

- Use the configured health checks plus `scripts/verify_stack_ready.py`; inspect Compose status
  and service logs on startup failure. Backend/scheduler/workers use existing restart policies.
- PostgreSQL and Kafka use named persistent volumes. Size storage and broker retention to actual
  workload; workflow payloads/results may contain sensitive data. Replication/HA is not provided.
- Back up PostgreSQL with provider snapshots or pg_dump, encrypt backups and rehearse restore.
  Database restoration alone cannot undo external task side effects or recreate lost broker data.
- For an upgrade, back up first, stop/drain submissions as appropriate, then rebuild/restart.
  Flyway applies additive migrations at application startup. V6 adds nullable full_name; old users
  retain their identity and can add a name later. Do not modify applied migration checksums.
- After upgrade validate health, login, project ownership, profile updates and one neutral
  Sha256Text workflow. Check the API-key route while polling and navigating.
- Add compatible workers manually with the documented SDK contract and operator credentials.
  `docker compose up -d --scale worker=5` scales the Java worker service; Kafka partition count
  and worker identity/session configuration bound useful concurrency. No autoscaler is implemented.
- Disable public registration externally if this installation is intended to be private. Existing
  in-process limits are not a distributed abuse-prevention system; multiple API replicas need a
  deliberate ingress policy. This project does not claim production-scale security certification.

The release report distinguishes source review, maintainer-reported runtime evidence and checks
actually executed for this archive. Do not equate a passing frontend build with deployment acceptance.
