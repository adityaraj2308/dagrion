# Security and operational boundaries

Dagrion's default deployment is a trusted, single-host development stack. It is designed
for a reproducible engineering demonstration, not an internet-facing multi-tenant service.
This review is a source/configuration audit, not a penetration test or a vulnerability scan.

## Controls present

- Generated DB/JWT/worker secrets; no shipped account/password. `init-env.py` creates `.env`
  exclusively with owner-only POSIX permissions and refuses overwrites. `.env`, `.runtime`,
  local credentials and build output are ignored by Git and Docker contexts.
- BCrypt account passwords; expiring issuer-validated HMAC JWTs. The dashboard uses
  sessionStorage, clears token/password/project data on sign-out, and never embeds worker secrets.
- Project access is checked server-side for runs, definitions, attempts and metrics. API keys
  are project-scoped, stored as SHA-256 hashes, and shown only at creation. Key creation/revocation
  requires the project owner. The dashboard hides newly created keys on project/page changes.
- Worker-only routes require the shared fleet credential; attempt/session/deadline checks then
  enforce ownership. Workers are trusted application processes, not sandboxed tenant code.
- Parameterized JDBC queries; validated identifiers/DAGs, bounded task counts/retries and 64 KiB
  application input/output limits. Nginx limits proxied request bodies to 128 KiB.
- Safe client error responses, explicit 401/403/404/409 handling and per-instance IP rate limits.
  Health/API documentation are public; Prometheus requires a separate metrics token.
- Exposed Compose ports bind to loopback. DB and Kafka are internal. Java runtime images use
  UID 10001. The frontend adds no-store, nosniff, frame protection, referrer policy and a same-origin
  Content Security Policy; no third-party fonts/scripts are required.
- No permissive cross-origin policy is configured. Production and Vite dev proxy use same-origin
  `/api` access. CSRF is disabled for stateless header credentials, not cookie sessions.

## Deliberately unresolved

| Boundary | Limitation / deployment requirement |
|---|---|
| Registration / identity | Self-service registration, no verification, password reset, MFA or roles. Restrict access before exposing the stack. |
| Global fleet | Any signed-in user can list global worker IDs/capabilities; project API keys cannot. This is an operator demo, not private tenant fleet isolation. |
| Worker secret | One trusted fleet credential, no per-worker certificate/ACL. Rotate carefully; sessions are not authentication secrets. |
| Browser JWT | sessionStorage is readable by injected JavaScript; CSP reduces exposure but does not make XSS harmless. No automatic refresh flow. |
| Transport | HTTP and plaintext inter-container Kafka; no TLS/SASL/ACL deployment by default. Keep it on a trusted host/network. |
| Rate limiting | In-memory, per backend instance/source address. Nginx clients share a backend source IP. No distributed quota or trusted forwarded-IP design. |
| Direct API port | Port 8080 bypasses Nginx's 128 KiB transport limit/CSP. Domain input/output validation still applies; enforce edge/body limits when deploying. |
| Logs and outputs | Handler exception strings and stored payloads can contain application data. Sanitize at source and restrict log/database access. No claim of universal redaction. |
| Containers / availability | Local single-broker Kafka, one DB, no resource budgets, HA/PITR drills or orchestration policy. Nginx follows its stock container privilege model. |
| Dependencies | Versions/lockfile exist; no online advisory audit was executable in this environment. Do not describe dependencies as vulnerability-free. |

Prometheus/Grafana mount credential files from a private `.runtime` directory; files are
readable inside the containers to accommodate their runtime users. Protect host ACLs on
Windows separately: POSIX mode tests do not verify Windows ACLs. The load override increases
API rate allowance and disables tracing; use it only on a disposable local benchmark stack.

No concrete production credentials or private-key blocks were found by the final archive
source scan. Fixture strings and SDK placeholders are not production credentials. A source
scan does not establish that credentials were never present in Git history. Scan history and
rotate any real exposed credential before publishing.

Report suspected issues privately to the repository owner through an available private
channel; this archive does not invent a contact address or a disclosure service.
