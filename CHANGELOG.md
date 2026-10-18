# Final continuation

## Final release fixes

- Mandatory verification for password accounts and legacy credentials; secure token behavior retained.
- Real SMTP/Mailpit local transport and test-fixture verification flow.
- Canonical transparent D/arrow vector, editorial auth layout and single account navigation entry.
- Archive clears working context; archived visibility never auto-selects resources.
- Definition metadata edits, guarded DELETE operations and immutable edit-as-new-draft flow.
- Additive V7 high-water mark prevents version-number reuse after unused deletion.
- Preserved API-key route isolation, palette, current-session password changes and distributed execution.


## Final product ship pass

- Fixed duplicate sibling React keys behind API-key route leakage; isolated route lifecycle.
- Added full-name registration/profile editing and nullable V6 migration; account-only settings.
- Refined account navigation, project switcher, contextual auth and transparent canonical favicon.
- Standardized 10-character/72-byte passwords and permanent DELETE confirmation.
- Added route/polling, identity, profile, password and destructive-action regressions.
- Preserved distributed engine, trusted proxy, worker model and existing session/archive fixes.


## Targeted password/session and archived-project fixes

- Password change retains its authenticated session, revokes other sessions and rejects unchanged passwords.
- Transactional active-project guards reject archived resource writes with HTTP 409 before mutation.
- Existing UI now disables archived mutations and re-enables them on restore; no redesign.
- Added HTTP integration coverage and three component tests; Java runtime verification remains blocked.


## Console product-quality continuation

- Refined auth and application hierarchy, dense resource tables and responsive layouts.
- Added local pending, accessible feedback/copy/JSON components and stable mutation state.
- Improved run inspection, immutable version selection, metrics and destructive settings.
- Added seven interaction tests and a page-by-page source audit in docs/UI_REVIEW.md.
- Backend, SDK, worker, migrations and proxy unchanged; runtime release gates remain open.


- Fix the custom verification-worker BootJar's missing Java target by setting Java 21.
- Preserve trusted forwarding, operator-managed workers and distributed-engine sources.
- Re-run frontend/Python checks and document actual Java outcomes and workspace limitations.

# Follow-up release candidate

- Trust only the configured Nginx peer for forwarded client IP/scheme; overwrite incoming forwarding headers and retain existing rate limits.
- Isolate the proxy network and document exact trust boundaries, HTTPS ingress and NAT limitations.
- Clarify operator-managed workers in onboarding and SDK/deployment documentation; no fleet secrets issued to user accounts.
- Keep forgot-password/verification-request responses generic during configured email-provider outages; discard undelivered tokens without logging sensitive data.
- Add proxy/rate-bucket, email-outage and fresh/upgrade migration regression tests.
- Record actual follow-up verification and remaining runtime gates in FINAL_REPORT.md.

# Candidate changelog

- Real account lifecycle, revocable sessions, hashed email links and optional Google/GitHub login.
- Ownership-scoped API access, project settings/deletion, version archives and one-time API keys.
- Blank JSON editors, validation/preview, immutable version inspection and responsive account UI.
- Production demo content removed; explicit fault fixtures separated from normal worker builds.
- Updated integration/authentication/security/architecture documentation and regression tests.
- Made the Gradle bootstrap executable in the packaged repository.
- Preserved orchestration core and prior measured benchmark evidence.

Release gates and exact validation outcomes: [FINAL_REPORT.md](FINAL_REPORT.md).
