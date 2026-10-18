# Security and deployment boundaries

Dagrion has user-owned projects and a trusted shared worker fleet. It is not a sandbox for
untrusted tenant worker code. Authentication and project ownership are separate from fleet
credentials and broker access.

| Boundary | Enforcement |
|---|---|
| Passwords | BCrypt; no stored plaintext; minimum 10 characters, maximum 72 UTF-8 bytes; no preloaded credentials |
| Sessions | Signed one-hour JWT plus live database session; logout/all/reset revocation |
| Account links | SHA-256 token hashes, bounded expiry, transactional single use |
| OAuth | Spring authorization-code flow with state/PKCE; verified provider email |
| User resources | Project ownership checked through definition/version/run/task ancestry |
| Project keys | Random 256-bit secret, SHA-256 hash only, shown once, owner revocation |
| Worker protocol | Separate installation secret, current session and attempt fencing |
| Worker listing | Only workers observed on the caller's owned project attempts |
| Metrics | Project authorization for API; separate bearer token for operator scrape |
| Bodies | Bounded backend request filter, including chunked bodies; nginx 128 KiB ceiling |
| Networking | Default localhost UI/API binding; private PostgreSQL/Kafka Compose services |

Secrets belong in ignored `.env` or deployment environment. `.env.example` contains empty secret
placeholders. Do not place passwords, API keys, reset links, provider tokens or customer data in
logs, task errors or output. Backend unexpected-error logging omits exception bodies. Application
handlers remain responsible for sanitizing errors that they return; execution errors are visible
to the project owner. Kafka/result/outbox data can contain workflow input/output: set retention,
backup and storage-access policies accordingly.

CSRF is disabled for header-authenticated stateless API routes; OAuth uses its own state/session
flow. No wildcard CORS is configured. Serve the UI/API on the same origin. nginx sets a restrictive
CSP, frame denial, nosniff and no-store. TLS is required outside localhost. Configure secure OAuth
session cookies and verified email before a public deployment.

## Configurable safeguards

| Setting | Default / ceiling |
|---|---|
| `AUTH_RATE_PER_MINUTE` | 20 per validated client IP, all auth routes combined |
| `API_RATE_PER_MINUTE` | 1,200 per validated client IP |
| `MAX_REQUEST_BYTES` | 131,072; permitted 1,024–1,048,576 (nginx remains 128 KiB) |
| `MAX_DAG_BYTES` | 120,000 |
| `MAX_DAG_TASKS` | 200 |
| `MAX_INPUT_BYTES` | 65,536 |
| `MAX_RUN_CONCURRENCY` | 1,000; per-run default 16 |
| `MAX_RUN_TIMEOUT_SECONDS` | 604,800; default 3,600 |

Task timeout is bounded 1–3,600 seconds, attempts 1–20, priority -100–100 and delays at most one
day. Run/dead-letter lists are capped at 100; other metadata lists are retained project records.
Configurable DAG/input/run limits may lower the existing hard contract, not enlarge it. Avoid
lowering limits below existing scheduled workload requirements without migrating those schedules.
The rate limiter is in-process and fixed-window, not distributed. Trusted proxy requests use the validated forwarded client address; untrusted peers use their
connection address. See the exact trust boundary below. OAuth provider initiation also needs ingress rate limits.

## Accepted operational limits

- No MFA, device/session inventory, brute-force distributed counter or enterprise roles.
- Provider-link ownership trusts verified email and the identity provider; no domain-transfer policy.
- Public signup has no CAPTCHA/email reputation service. Email request timing is not padded.
- External delivery happens inside the account transaction; delivery/commit ambiguity is possible.
- Worker secrets are installation-wide; workers can access broker payloads and trusted endpoints.
  Per-project API ownership does not make the shared execution fleet a tenant sandbox.
- Browser JWTs live in sessionStorage; XSS can access them. CSP and dependency review remain important.
- Expired account tokens/sessions and operational history need a retention job at sustained traffic.
- Deleting database records cannot erase existing Kafka records, backups or external effects.
- Dependency declarations/lockfiles are pinned; no claim of a fresh vulnerability-database audit is made.

Before hosting, complete real provider tests, TLS/ingress review, backup/restore rehearsal and all
Java/PostgreSQL/distributed regression gates. Do not infer production readiness from local tests.

## Trusted forwarding and client rate-limit identity

Spring uses `server.forward-headers-strategy=native`: Tomcat's RemoteIpValve rewrites the
servlet peer address and scheme **before** the authentication/rate-limit filter. No application
code reads X-Forwarded-For, and no ForwardedHeaderFilter is installed. Standalone startup uses
`TRUSTED_PROXY_REGEX=(?!)` (trust nobody). Never replace this with a broad private-network regex.

Compose puts Nginx and the API on a dedicated `172.30.98.0/29` network. Nginx has `172.30.98.2`,
the API has `172.30.98.3`, and the API trusts exactly the former. Nginx is not on the database/
worker network. It **overwrites** X-Forwarded-For with its connection peer and X-Forwarded-Proto
with its own scheme, and strips alternative Forwarded/host/port/real-IP headers. Direct requests
to the localhost backend port remain untrusted, including requests carrying forged headers.
Separate legitimate proxy clients therefore use separate existing rate-limit buckets; changing
an arbitrary header on a direct connection does not rotate the bucket. Limits are unchanged.

For HTTPS, terminate TLS at this Nginx and enable secure OAuth cookies. If an external load
balancer terminates TLS instead, explicitly configure Nginx's real-IP module to trust only that
balancer's exact addresses and firewall Nginx from other upstream paths. Derive the scheme only
from that verified hop; do not pass arbitrary client X-Forwarded-Proto. Adjust the deployment
configuration deliberately and rerun spoofing tests. A NAT or Docker Desktop gateway can collapse
multiple connections to one source address before Nginx; headers cannot safely recover identities
lost at that network boundary. Configure the actual ingress topology accordingly.

If this subnet overlaps a host/VPN network, change the proxy subnet, both static addresses and
the exact backend regex together. Do not attach untrusted containers to the proxy network or
publish the backend publicly. Proxy trust is based on network peer identity, not a shared header
secret. Rate limits remain per backend process; multi-replica public hosting also needs consistent
ingress enforcement. OAuth initiation is still subject to provider/ingress abuse controls.
