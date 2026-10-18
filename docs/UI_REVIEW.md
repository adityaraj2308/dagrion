# Final console source audit

**PASS — source/component review. BLOCKED / NOT VERIFIED — rendered browser review.**
Chromium is absent in this environment. The following is an individual review of final source
and automated component behavior, not a pixel-level visual approval or a claim of live workflows.
No product screenshots were fabricated. The maintainer supplied real runtime evidence for the
preceding candidate; this pass does not relabel that as newly executed evidence.

| Surface | Final review and treatment |
|---|---|
| Login | Compact branded panel; blank fields; current-password; password visibility; contextual verification error; normal footer only login navigation. |
| Signup | Complete required name; blank identity/password fields; Unicode-safe name storage; 10-character/72-byte policy; truthful provider-dependent feedback. |
| Forgot Password | Email-only request; unavailable-provider explanation; generic acknowledgement; stable inline failures. |
| Reset Password | Token-based flow; new-password autocomplete; same byte-aware validation; success returns to login. |
| Account Settings | No project selector, banner, creation form or project polling; constrained Profile/Security/Sessions/Delete sections. |
| Overview | Real latest-100 counters; compact workflow-development next action; recent executions remain visible; no fake telemetry. |
| Projects | Independent creation form; predictable explicit selection; no shared API-key label state. |
| API Keys | One route-owned panel, unique identity, one-time secret/copy, metadata and revoke; regression across polling/navigation/project changes. |
| Project Settings | Rename/archive separate from permanent deletion; archived name controls disabled; restore preserved. |
| Archived Project | Restrained read-only banner and safe historical navigation; creation/action controls disabled; restore/delete available. |
| Workflow Definitions | Blank new drafts; useful empty state; explicit definition selection; operator-fleet contract. |
| Workflow Editor | Monospace scrollable editor; Format independent of business validation; safe syntax errors; Validate/Publish near draft. |
| Workflow Versions | Immutable published JSON; latest/date/archive state; explicit selection remains stable during archive visibility changes. |
| Start Workflow | Blank object input; validation; local pending; version/concurrency/time controls; archived submissions disabled. |
| Runs | Dense filtered table; readable states, IDs and stored-time durations; scoped empty state. |
| Run Detail | Status/facts/progress, dependency graph, task selection and attempt history; JSON copy and contained scrolling; errors/timeouts retain actual engine states. |
| Workers | Account-visible fleet only; state/heartbeat/capabilities; operator-managed explanation; no credential exposure or autoscale claims. |
| Metrics | Real retained-history counters/percentiles; no-data versus zero distinction; stale observations retained on errors. |
| Dead Letter | Compact task/failure/count/time context; run inspection; no-match and empty guidance. |
| Sidebar | Consistent navigation hierarchy and active state; route changes leave shell mounted. |
| Account footer | Compact name/email, settings and ghost logout actions; legacy email fallback; no decorative feature slogans. |
| Project switcher | Native keyboard-operable disclosure, search/select and styled visibility switch; selection preserved; Escape and selection close the disclosure. |
| Dialogs | Specific titles/actions; native modal containment/Escape; safe initial Cancel focus; deferred focus restoration; DELETE required only for permanent deletion. |
| Toasts | One bounded system; success/error/warning/info; live roles; manual dismissal; repeated identical messages coalesced. |
| Empty states | Context-specific next steps; no synthetic projects or user data; no filler illustrations. |
| Loading states | Local button/form pending; route stays mounted during polling and mutations; no new global busy overlay. |
| Error states | Safe messages, accessible inline/toast feedback, retained drafts, account/metric retry actions. |
| Laptop source layout | Compact auth spacing and height breakpoint; bounded settings, compact header switcher, dense tables. |
| Tablet source layout | Facts/counters adapt to two columns; constrained panels and wrapping actions. |
| Mobile source layout | Collapsible navigation, full-width switcher, stacked email identity, table/code overflow, bounded dialogs/toasts. |

## Lifecycle regression evidence

Before the fix, the regression recorded **22 duplicate sibling-key warnings**. On the projects
route, ApiKeys and ProjectSettings both used `key={project}`. Other resource panels reused the
same key in the sibling set. Duplicate keys violate React identity rules and can retain/duplicate
unexpected DOM across reconciliation; this is the identified root cause, not an accumulating
API response or a CSS issue. Exact browser multiplication was reported by the maintainer, not
reproduced in a browser here.

Each resource now has a distinct prefixed key. A route/project-keyed workspace boundary isolates
page contents while preserving them through polling. A navigation epoch rejects responses from
older visits, including away-and-back navigation. Timers are cleared on effect cleanup and unmount;
account pages do not run project polling. The regression tests select projects repeatedly, poll
multiple times, traverse seven unrelated routes and assert one API-key heading on its route,
zero elsewhere, no duplicate-key warnings and no timers left after unmount.

## Accessibility and visual evidence boundary

Source supplies labels, focus-visible, native disclosure/select/dialog semantics, keyboard task
nodes, textual statuses, reduced motion and accessible feedback. Palette tokens centralize core
surfaces and semantic status colors. The single transparent favicon is reused in auth/sidebar;
light/dark SVG treatments preserve the same geometry. These are source facts.

Browser contrast measurement, actual laptop/mobile paint, screen-reader output, native dialog
focus travel, scroll retention, console errors and live mutation behavior remain BLOCKED / NOT
VERIFIED in this environment. They are not claimed passed by component tests.

## Release-fix source audit — 2026-10-18

This section records **source/component review**, not browser screenshots or visual runtime
acceptance. The authoritative base was the newly uploaded candidate, not an older snapshot.

| Surface | Final source review |
|---|---|
| Login/signup/forgot/reset | Existing palette/controls retained; aligned editorial shell, no floating tile; minimum-10 helper; byte limit only on error |
| Verify/check-email | Explicit verification, success/continue, invalid-link recovery, resend pending and provider-unavailable states |
| Sidebar/account | Account destination only in footer; full-name profile and compact identity preserved |
| Project switcher/settings | Archive clears selected context; visibility toggle never selects; manual archived inspection retains restore/delete |
| Definitions/editor | Metadata edit; DELETE-confirmed unused definition removal; immutable versions copy to a distinct draft |
| Versions | Archive clears selection; hidden by default; manual archived inspection; used deletion unavailable; server guard authoritative |
| Version actions | Dedicated top spacing and wrapping separate actions from immutable JSON |
| Overview/API keys/runs/run detail | Existing page composition retained; key-panel route/polling regression passes |
| Workers/metrics/dead letters | Existing operational views and operator-managed worker model unchanged |
| Dialogs/feedback | Existing native dialog focus/Escape behavior retained; definition/version deletion labels added; local pending/toasts preserved |
| Branding | Two manually traced D/arrow paths, flat periwinkle, no raster/background/filter; shared favicon/Brand asset |

Final component suite: 35 passing tests. Desktop/mobile browser geometry, actual focus behavior,
favicon rasterization at tab sizes and live-provider states remain NOT VERIFIED in this environment.
