# Accounts, providers and session security

## Local and public configuration

`python scripts/init-env.py` creates random database, JWT and fleet secrets in ignored `.env`.
`.env.example` contains configuration names and empty secret values only. It is not a usable
credential set. Recreate backend/scheduler containers after changing environment variables.

Password registration requires a full name and 10–72-character password, with an additional
72 UTF-8-byte BCrypt limit. Email is trimmed, normalized to lowercase, and syntax-validated;
only verification proves ownership. Signup creates an unverified empty account and sends a
verification email without issuing a session. Login is denied until verification succeeds.
Every bearer session and project API key also requires a verified account, including legacy
credentials. There is no configuration flag to bypass verification. Unconfigured delivery
blocks password registration with HTTP 503 and leaves the stack healthy; OAuth remains optional.
For local testing use the real SMTP catcher in [local development](../LOCAL_DEVELOPMENT.md).

Public deployment requires HTTPS, a fixed `PUBLIC_APP_URL` without trailing slash, verified
email delivery, strong secrets and a trusted reverse proxy. Set the session cookie secure flag
for OAuth via `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`. Keep HttpOnly and SameSite=Lax.
Browser API access uses an Authorization header, not authentication cookies. OAuth alone uses
a short-lived server session for state/nonce/PKCE and destroys it after callback.

## Google

Create an OAuth web application in Google Cloud, configure its consent screen and authorized
users while in testing, and provide `GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET` through `.env`
or the deployment secret mechanism. Register the exact redirect:

`http://localhost:3000/api/auth/oauth2/callback/google`

For deployment replace the origin with `PUBLIC_APP_URL`. OIDC requests profile/email/openid;
Spring Security validates provider identity tokens. Email must be provider-verified.

## GitHub

Create a GitHub OAuth App. Set its homepage to `PUBLIC_APP_URL` and callback to:

`http://localhost:3000/api/auth/oauth2/callback/github`

Configure `GITHUB_CLIENT_ID` / `GITHUB_CLIENT_SECRET`. The scopes are `read:user` and `user:email`.
The backend fetches `/user/emails` and accepts only the primary, verified email; a public-profile
email alone is insufficient. Keep secrets exclusively on the backend.

OAuth callback success redirects a random, one-minute, one-time handoff in the URL fragment.
The dashboard removes the fragment and exchanges the code for a regular revocable session.
The JWT itself is never placed in the redirect URL. Provider tokens are not stored in the
application tables. An unconfigured provider stays disabled in the UI.

## Account linking policy

The unique provider/subject identity remains stable across subsequent logins. A new provider
identity may join an existing account only when both the provider email and existing account
email are verified. An existing unverified account is not linked: request a verification email and verify it first.
No linking by display name, public profile field or unverified email is accepted. Providers
must be trusted to attest email ownership; enterprise/domain-transfer lifecycle management and
manual identity unlinking are outside this project's current scope.

## Email providers

Configure one of:

| Provider | Variables | Sending endpoint |
|---|---|---|
| Resend | `EMAIL_PROVIDER=resend`, `EMAIL_API_KEY`, `EMAIL_FROM` | `https://api.resend.com/emails` |
| Brevo | `EMAIL_PROVIDER=brevo`, `EMAIL_API_KEY`, `EMAIL_FROM` | `https://api.brevo.com/v3/smtp/email` |
| SMTP | `EMAIL_PROVIDER=smtp`, `EMAIL_FROM`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_STARTTLS` | Your SMTP provider |

`EMAIL_FROM` must be a verified bare sender address. Configure domain DNS/SPF/DKIM with the
provider. `AccountMail` is the delivery interface; `TransactionalMail` implements bounded HTTP
requests and SMTP through Spring Mail. SMTP defaults to port 587 with mandatory STARTTLS;
only the explicit local Mailpit override disables TLS on its private development network. Delivery errors are sanitized. There is no fake mail,
console token, preloaded account or provider bypass.

Reset and verification tokens contain 256 random bits; only SHA-256 hashes are stored. They
expire after a fixed 30 minutes (not environment-configurable) and are consumed transactionally under an account lock. A new token
invalidates an older token of the same purpose. Forgot-password responses do not reveal whether
the account exists, including when a configured provider is unavailable: the request still returns a generic acknowledgement, the undelivered token is removed, and a sanitized operational warning is logged. An entirely unconfigured provider returns the same unavailable response for all addresses. The response timing is not padded: use edge abuse protection for public
hosting. External delivery occurs before transaction commit; a delivery/commit ambiguity may
require requesting a new link. A durable email outbox is a future reliability improvement.

## Sessions and password lifecycle

JWTs have a one-hour expiry and a database session ID (`jti`). Every authenticated JWT request
checks that row and the account verification state. Logout deletes the current row; logout-all and password reset revoke all rows. Password change
retains the current authenticated session and deletes every other session for the account,
without extending the retained session expiry. It verifies the current password, rejects an
identical new password with HTTP 400, and checks session ownership/expiry under the account lock.
The session ID comes from the signed bearer token, never the request body. Password change and
reset also clear outstanding account tokens. There is no refresh-token system.
Already-running requests may complete after revocation; revocation affects subsequent checks.
Existing pre-migration JWTs without session IDs are deliberately invalidated; log in again.

Account deletion requires the literal confirmation DELETE and deletes owned resources transactionally. Active
runs must first be cancelled or finished. API keys are removed with their projects. Shared
workers, broker records and anonymized quarantine entries are installation infrastructure,
not user-owned records. Apply independent broker retention and operational backup policies.

## Acceptance checks before publishing

Use your real test mailbox and configured provider applications to verify registration,
verification, reset expiry/reuse, logout, session invalidation, provider success/cancel/error,
account linking and domain callbacks. Automated tests use a test-only capturing mail adapter;
they do not prove external deliverability. Never publish provider secrets or test links.

Protocol references: [Spring OAuth login](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/advanced.html),
[Google OIDC](https://developers.google.com/identity/openid-connect/openid-connect),
[GitHub emails](https://docs.github.com/en/rest/users/emails).

## Full-name profile

Signup requires the complete full name; it is trimmed and validated without a restrictive name
regex. V6 adds a nullable `full_name` column so existing and OAuth accounts upgrade without
invented names. Account Settings can update the value with `PATCH /api/auth/me`. Compact
navigation derives the first whitespace-separated part for display only, falling back to email.
No OAuth name claim is currently imported. Existing unverified users must request a link from
the verification-required login screen. Existing sessions/keys cannot bypass this requirement.
