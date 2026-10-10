# Verification and release gates — final polish, 2026-10-10

## Evidence provenance

**Owner-verified baseline:** the project owner reports successful local Compose startup and
readiness, backend unit and PostgreSQL/Testcontainers integration tests, Java SDK tests,
14/14 Python SDK tests, smoke and the complete 1/5/20 intermediate benchmark matrix after
the final completion timestamp fix. Every intermediate cell completed all 1,000 workflows
and 10,000 tasks with zero workflow failures, submission errors, negative scheduling samples
and invalid attempt timestamp ordering. See [BENCHMARKS.md](BENCHMARKS.md).

These measurements were supplied for this pass; raw logs, benchmark JSON and hardware
metadata were not attached. The source archive identifies commit
`59ab93af3740eea5f2c1f6771097bafa14b799a7`. No source-commit-to-run attestation is fabricated.
`docs/verification/unit-results.json` and `performance-pass.json` are retained historical
records, not a description of this final candidate's current validation.

**Final candidate:** this environment executed the checks below. Engine ownership, scheduler,
worker protocols, all migrations, benchmark and failure-injection harnesses were byte-compared
with the input archive and preserved. `AttemptService.result()` and its causal completion
invariant are unchanged. Runtime Java changes are limited to metric reporting; two new metrics
integration tests still require a working Java/Docker environment.

## Commands and actual outcomes

Run from repository root. Python executable was Python 3.12.14; frontend helper tests ran on
the provided Node runtime. Absolute ephemeral output/cache paths below are shortened to
`../final-validation/`; this does not describe benchmark hardware.

| Command | Outcome in this pass |
|---|---|
| `java -version` | Failed, exit 127: launcher could not load `libjli.so` |
| `gradle --no-daemon :backend:test :backend:integrationTest :sdk:java:test :backend:bootJar :workers:java:bootJar` | Could not launch: `gradle` executable absent; none of these tasks executed |
| `PYTHONPATH=sdk/python/src python -m unittest discover -s sdk/python/tests -v` | 14 passed |
| `PYTHONPATH=scripts python -m unittest discover -s scripts/tests -v` | 16 passed (includes 2 new secret-initialization checks) |
| `npm test --prefix dashboard` | 4 passed; dependency-free TypeScript formatting/filter tests only |
| `npm ci --prefix dashboard --offline --ignore-scripts --cache ../final-validation/npm-cache` | Failed, exit 1: locked packages unavailable (`ENOTCACHED`) |
| `npm run build --prefix dashboard` | Failed, exit 127: `tsc` unavailable; React/TSX typechecking and Vite bundling did not run |
| `python -m pip wheel --no-deps --no-build-isolation ./sdk/python -w ../final-validation/wheels` | Wheel built successfully with installed build tooling |
| `python -m compileall -q sdk/python/src workers/python scripts` | Passed |
| `docker compose config --quiet` | Could not launch: Docker executable absent |
| `bash -n scripts/load-matrix.sh scripts/profile-scheduler.sh infra/topics.sh` | Passed |
| `sh -n gradlew` | Passed |

**34 executed tests passed.** Python SDK negative-case tests intentionally log exceptions
while their assertions pass. The fake-stack benchmark tests now stub platform metadata so
Windows platform detection cannot accidentally call their mocked subprocess transport.
No Windows run was executed here; this is an isolated portable fixture correction.

All source YAML parsed, local Markdown file links resolved, supplied source files remained
present, and the credential/private-key pattern scan found no concrete credential candidates.
These are static checks, not Compose startup, vulnerability scanning or full security testing.
The original migrations and critical engine files were byte-verified against the supplied ZIP.

## What has not been verified for this candidate

- Java unit/SDK/integration tests and backend/worker JARs: Java/Gradle unavailable.
- React TSX compilation, production bundle and Nginx/CSP behavior: dependencies unavailable;
  package registries are outside this environment's permitted network access.
- Compose runtime, PostgreSQL metric aggregates/NaN behavior, Kafka/failure injection and demos:
  no Docker. Those conditional live commands were not run against a nonexistent stack.
- Visual/keyboard/responsive browser QA of the running product: no runnable full stack/build.
  No screenshots were generated. Layout improvements are implemented but not visually certified.
- Online dependency advisory scanning and cloud deployment: not executed.
- No additional throughput runs or giant benchmarks were run; supplied measurements are unchanged.

## Release recommendation: NOT READY

The owner-verified baseline is strong, but this candidate changes the UI and metric queries.
Missing production frontend build, real DB regression execution and live UI checks are release
gates, not proof of a code defect and not minor enough to silently waive. Do not tag `v1.0.0`
until the following checks pass on a capable runner:

1. Run `.github/workflows/ci.yml` on the candidate branch. It includes all Java tests/JARs,
   frontend tests/build, Python tests/wheel, Compose readiness, failure injection and demos.
   Testcontainers failures remain fatal. Review the two new metric integration scenarios.
2. Start the built console. Verify login/register/sign-out, empty project setup, navigation,
   project switching during polling, run filters, DAG keyboard selection, attempts and payloads,
   failed request/retry state, worker fleet, metrics with no samples, and key creation/hiding/revocation.
   Check both a narrow viewport (around 390px) and desktop; ensure horizontal overflow stays inside
   tables/graphs. Inspect the console for CSP errors. Use a real stack; don't substitute static mocks.
3. Run the 100-workflow smoke benchmark to guard delivery/instrumentation after the merge candidate.
   Repeating the large benchmark is unnecessary for these changes. Retain actual logs/JSON and the
   already measured intermediate artifacts with exact hardware/configuration when available.
4. Review the final diff; then merge the validated candidate and create the tag. No merge, GitHub
   workflow trigger, tag, deployment or release was performed from this environment.

The README, interview guide and resume bullets distinguish local evidence from production
claims. The absence of a new release tag does not invalidate the supplied baseline measurements.
