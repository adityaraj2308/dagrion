# Final desktop auth viewport-fit correction

Date: 2026-10-19 (Asia/Calcutta).
Baseline: the immediately preceding delivered fidelity-pass `dagrion-final.zip`.

## Changes — PASS (source implementation)

Only desktop two-column auth layout sizing and spacing changed. The inherited shared-shell `max-width:880px` was still constraining the desktop grid. The desktop-only rule now explicitly sets `width:100%` and `max-width:none`, retaining the existing 59/41 split and `min-height:100svh`.

The right content uses border-box sizing, maximum outer width 660px, horizontal padding of 24–48px instead of 36–92px, and vertical padding of 20–32px instead of 40–76px. This provides substantially more usable headline/form width. The existing explicit headline line break and font sizing are unchanged. At the requested viewport widths, calculated form widths are approximately 492px (1366), 553px (1536), and 564px (1920), allowing the intended two-line login headline without reducing its font.

Logo/content gap is now 16–24px; heading margins are 14px; description bottom margin is 18px; OAuth margins are 14px/12px; divider margins are 12px; field margins are 10px with a 6px label gap; footer top margin is 16px. Controls remain 44–50px high according to viewport height. Nothing is hidden or removed.

The complete unchanged SVG is rendered inside a `calc(100svh - 32px)` high viewport with its original viewBox and default aspect-ratio preservation. It remains centered with all task and floating feature cards intact. No node positions, paths, colors, effects, icons or artwork were edited.

Desktop scrolling is addressed through real width/height budgeting and tighter spacing, not page clipping, CSS zoom, transforms or hidden controls. The composition can still grow if unusually long errors, accessibility text scaling or exceptionally short windows require scrolling. Actual no-scroll behavior at 1366×768, 1536×864 and 1920×1080 remains browser-unverified.

Below the existing 1100px breakpoint, no rules changed. Transactional screens retain their existing centered layout. Auth logic, fields, helper text, controls and navigation are unchanged.

## Files changed

- `dashboard/src/style.css` — desktop auth sizing and spacing only.
- `FINAL_REPORT.md` — this report; prior reports retained below.

Every other source file is byte-identical to the preceding delivered archive, including Auth.tsx, AuthVisual.tsx, branding assets, backend, workers and unrelated frontend pages. No files added or deleted.

## Validation

| Check | Status | Result |
| --- | --- | --- |
| `npm --prefix dashboard test` | PASS | 41 tests; 0 failures, 0 skipped. |
| `npm --prefix dashboard run build` | PASS | TypeScript and Vite production build; 44 modules. |
| Source/ZIP comparison | PASS | Only CSS and this report changed; archive bytes match the inspected source tree. Hidden configuration and GitHub workflows retained. |
| Desktop no-scroll and exact headline wrap in rendered browser | NOT VERIFIED | No browser rendering performed. The CSS addresses the observed width constraint and vertical budget; actual target viewport checks are not claimed. |
| Backend/runtime tests | NOT VERIFIED in this pass | No backend changes; unrelated runtime suites not rerun. |

---

## Prior report history

# Final auth visual fidelity pass — 2026-10-19

## Approved reference and implementation — PASS

The attached `Dagrion Workflow Control Login(2).png` was opened and visually inspected as the primary approved specification. This pass replaces the previous small diagram and numbered feature row, rather than retaining them as the design target.

Desktop Login and Create Account use the full viewport width in a 59% visualization / 41% authentication split. A low-contrast divider spans the visual column. The form is inset with responsive padding and widened to closely follow the reference proportions. The illustration shares the reference's 980 × 940 coordinate composition: ingest above transform/enrich, validate at the merge, then publish/notify. Floating Durable state, Reliable retries and Distributed workers cards occupy the reference's top-left, mid-right and lower positions.

Native SVG supplies distinct task icons, success checks and pending rings, curved arrowed dependencies, dashed final branches, periwinkle edge illumination, small activity points, faint orbital paths and a dotted background. Elevated card surfaces, highlighted borders and soft shadows reproduce the reference's depth. Existing palette colors are reused; canonical logo and favicon files are unchanged. No screenshot background, external icon package, new dependency or decorative API call was introduced. This is a static conceptual illustration, not runtime data.

No animation was added. There is no new motion to disable under prefers-reduced-motion. The decorative diagram is aria-hidden and non-focusable, leaving keyboard interactions unchanged.

## Responsive behavior — PASS (source/component review)

At widths below 1100px the diagram and divider are absent and the existing centered single-column form is retained. Transactional states continue using their existing centered presentation. Login and Signup share the same illustration component and viewport-height composition; switching modes does not remount the illustration. On shorter screens, normal document scrolling accommodates the form without placing decorative content before it.

## Files changed

- `dashboard/src/components/AuthVisual.tsx` — replaces the simplified illustration with reference-matched native SVG cards, icons, callouts, connections and atmosphere.
- `dashboard/src/style.css` — replaces the prior desktop-auth styles with the full-width split and reference proportions; other page styles remain unchanged.
- `FINAL_REPORT.md` — this report; prior reports retained below as historical evidence.

No files added or deleted. All other original files, including `Auth.tsx`, backend source, migrations, SDKs/workers, application shell, project/version/API-key code, branding and dependency manifests, are byte-identical to the uploaded candidate. No auth logic or navigation change was made.

## Validation

| Check | Status | Result |
| --- | --- | --- |
| `npm --prefix dashboard test` from repository root | PASS | 41 tests, 0 failures, 0 skipped. Existing tests retained without edits. |
| `npm --prefix dashboard run build` from repository root | PASS | TypeScript and Vite production build, 44 modules. |
| Scope comparison against uploaded ZIP | PASS | Only the three listed files changed. |
| Exact final source archive | PASS | All source and hidden configuration/workflow files retained; packaged bytes compared with the inspected tree. Dependencies and generated build outputs excluded. |
| Rendered browser fidelity and responsive viewport checks | BLOCKED / NOT VERIFIED | No local Chromium/Chrome executable available. Reference image and final source inspected, but the running page was not viewed in a browser. Pixel-perfect fidelity is not claimed. |
| Backend/Python/runtime checks | NOT VERIFIED in this pass | Not rerun for this visual-only change. No backend/Python source was modified. Prior local verification remains owner-supplied historical evidence. |

---

## Prior report history

# Dagrion — visual-only desktop auth update

Date: 2026-10-19 (Asia/Calcutta).
Baseline: supplied `dagrion-final(20261018-194908).zip`.

## Implementation — PASS

Login and Create Account now use the shared auth shell with a centered, maximum 1240px two-column composition at viewport widths of 1100px and above. The grid allocates approximately 53.5% of column space to the illustration and 46.5% to the existing auth panel, with a responsive gutter and outer margins. The form remains capped at its existing 440px width.

The left panel is a lightweight, static SVG workflow DAG with thin directed dependencies, restrained node cards and indicators, a subtle CSS dot grid, and the three requested product concepts. It is an abstract illustration, not runtime records. It makes no requests and adds no dependencies or raster assets. Decorative SVG content is hidden from assistive technology and contains no focusable controls. Supporting concept text remains accessible.

Below 1100px, the decorative panel is hidden with no empty column; the existing centered single-column form remains. Check-email, verification, forgot-password and reset-password states retain the focused centered presentation. No animation was added, so there is no new motion to suppress for reduced-motion preferences.

Current palette, logo/favicon, login copy, typography and form/button styles are preserved. Auth.tsx changes are limited to one import and layout wrappers/conditional illustration rendering. All existing effects, API calls, state cleanup, verification, navigation, validation and handlers are unchanged.

## Files changed

- `dashboard/src/components/Auth.tsx` — shared composition wrapper.
- `dashboard/src/components/AuthVisual.tsx` — new static SVG/product-concepts component.
- `dashboard/src/style.css` — scoped desktop grid and illustration styling.
- `dashboard/tests/interaction-cases.tsx` — focused layout ownership regression.
- `FINAL_REPORT.md` — this update; previous report retained below.

No files deleted. Backend, migrations, workers, project/version/archive components, API keys, dependencies and canonical branding assets are byte-identical to the supplied candidate.

## Checks

| Check | Status | Result |
| --- | --- | --- |
| `npm --prefix dashboard test` (repository root) | PASS | 41 tests, 0 failures, 0 skipped; existing 40 retained. |
| `npm --prefix dashboard run build` (repository root) | PASS | TypeScript and Vite production build; 44 modules. |
| Focused layout test | PASS | Illustration appears once on Login/Signup, is absent on Forgot Password, SVG is decorative, shared auth content remains singular, and Signup fields remain blank. |
| Source preservation and ZIP comparison | PASS | Only the five listed files differ; all other original files retained unchanged, including hidden configuration/workflow files. |
| Rendered desktop/mobile visual verification | BLOCKED / NOT VERIFIED | No local browser executable available; responsive CSS and component structure inspected, but real viewport rendering, focus and contrast were not browser-tested. |
| Exact reference-image comparison | BLOCKED / NOT VERIFIED | No mockup image accompanied the current attachment; implementation follows the detailed written composition. |
| Backend/Python/runtime checks | NOT VERIFIED in this visual-only pass | Unrelated source unchanged; prior owner runtime evidence is not claimed as a new execution. |

---

## Previous surgical-pass report (historical evidence)

# Dagrion — final surgical release-fix report

Scope: final auth UX and canonical branding fixes applied directly to the supplied `dagrion-final(20261018-192204).zip` candidate. No older source snapshot was restored.

## Results

| Item | Status | Implementation |
| --- | --- | --- |
| Canonical logo/favicon | PASS | App branding and HTML favicon reference `dagrion-mark-35d48b96b1a4.svg`. Its SVG bytes, geometry, transparent background and periwinkle color are identical to the candidate's in-app mark. The content-hashed URL replaces the old cached favicon URL. |
| Auth vertical layout | PASS (source) | Every auth state shares one viewport-aware shell and one coherent logo/content block. Removed the short-height rule that forced top alignment; retained responsive sizing and natural overflow on small screens. |
| Blank signup | PASS | Deliberate auth navigation clears name, email, password, visibility, errors, notices and stale reset/verification state. Create another account starts blank. |
| Duplicate signup | PASS | Registration HTTP 409 maps to “An account with this email already exists. Log in instead.” Other endpoints retain their existing handling. |
| Check your email | PASS | Target email and inbox/spam guidance, primary resend, immediate wrong-email action, full-width inline feedback and restrained back-to-login action. Existing email configuration and rate-limit behavior retained. |
| Automatic verification | PASS | Tokenized entry automatically submits to the existing backend endpoint. Shows processing, then success or a safe link-unavailable state. A shared request ref avoids duplicate submissions during React StrictMode effect replay. No second Verify button. |
| Verified screen | PASS | Shared shell, “Email verified”, “Your Dagrion account is ready.” and one consistent primary Continue action. |
| Same-tab Continue | PASS | Continue changes auth mode to login in the current component/tab. No new-window or external navigation API is used for this action. |
| Auth state cleanup | PASS | Navigation resets transient form state; check-email intentionally retains the just-submitted email. Reset completion preserves its deliberate success notice. |

The baseline already referenced the same SVG for app branding and favicon. A stale browser favicon cache is a plausible explanation for the reported visual discrepancy, not a browser-confirmed diagnosis. The final asset has one canonical geometry and a new content-addressed URL.

The server deliberately returns a combined invalid/expired-token error. The UI preserves that safe response and explains expiry/already-used possibilities rather than claiming it can distinguish them. Verification remains server-authoritative; hashing, expiry, single-use handling and rate limiting are unchanged.

## Checks actually executed

Commands below ran from the repository root.

| Command | Status | Result |
| --- | --- | --- |
| `npm --prefix dashboard test` | PASS | 40 tests; 0 failures, 0 skipped. |
| `npm --prefix dashboard run build` | PASS | TypeScript and Vite production build; 43 modules transformed. |
| `PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v` | PASS | 14 tests. |
| `PYTHONPATH=scripts python3 -m unittest discover -s scripts/tests -v` | PASS | 19 tests. |
| Backend/Java auth tests | NOT VERIFIED in this pass | Not rerun: no backend code or configuration changed. |
| Real browser, Mailpit and Docker flows | BLOCKED / NOT VERIFIED in this pass | No browser executable or Docker command available in this environment. Rendered vertical balance, actual browser favicon cache refresh and live email-link navigation need the planned short local check. |

The owner supplied prior successful local evidence for fresh Docker/PostgreSQL/Flyway startup, readiness, Mailpit verification/reset, project/version behavior, API keys and real workflow execution. That evidence is preserved as prior owner verification, not represented as newly executed here.

## Focused regression coverage

Five additional interaction tests bring the existing frontend suite from 35 to 40 tests:

- Fresh signup clears login values, names, visibility and stale errors.
- Duplicate email signup displays deliberate copy rather than raw resource-conflict text.
- Tokenized verification auto-submits exactly once under StrictMode, displays progress and success, and Continue stays in the current tab.
- Expired and generic invalid/used verification errors render safely without a second verification action.
- Check-email retains the correct email, presents resend feedback at content width, and Create another account clears state.

Updated the existing verification interaction test for automatic submission. Branding assertions verify a single canonical content-hashed SVG, matching app/favicon references, no stale favicon reference, and no background tile. Existing API-key route isolation, archive and other frontend regressions remain in the passing suite.

## Files changed

- `dashboard/index.html`
- `dashboard/src/components/Auth.tsx`
- `dashboard/src/components/Feedback.tsx`
- `dashboard/src/style.css`
- `dashboard/tests/branding.test.mjs`
- `dashboard/tests/interaction-cases.tsx`
- `FINAL_REPORT.md`

Added: `dashboard/public/dagrion-mark-35d48b96b1a4.svg` (byte-identical rename of the existing canonical mark).

Deleted: `dashboard/public/favicon.svg` (replaced by the content-hashed canonical filename).

## Preservation and packaging

PASS: byte comparison against the supplied ZIP confirms that backend source, migrations, worker/SDK source, orchestration, trusted proxy configuration, Docker configuration, project/version UI, API-key UI, application shell and workflow files are unchanged. Current colors and login composition are preserved. No new dependencies were added.

The final ZIP contains the inspected source tree, including hidden GitHub/configuration files. Local dependencies, build output, caches and local environment secrets are excluded. No screenshots or runtime results have been fabricated.

Implementation and available automated checks: PASS. Final rendered-browser/local acceptance check: NOT VERIFIED here; use the planned short local verification before GitHub upload and deployment.
