# Pre-CI hardening verification

Recorded 2026-10-08. This is a hardening pass over the existing Pass 2 repository. No scheduler redesign, new product feature or dashboard redesign was introduced. All 32 integration scenarios and the original seven backend unit tests remain.

## Actually executed

| Check | Result |
|---|---|
| Backend unit tests | 16 passed |
| Java SDK unit tests | 3 passed |
| Python SDK unit tests | 14 passed |
| Readiness-script unit tests | 4 passed |
| **Total** | **37 passed, zero failures/skips** |
| Backend, Java SDK, Java worker compilation and JARs | Passed |
| Integration source compilation | Passed; 32 scenario methods retained |
| Dashboard clean dependency install + TypeScript/Vite build | Passed; 29 modules |
| Python wheel + source compilation | Passed |
| Container Java health probe compilation | Passed |
| Nine source YAML files and Grafana JSON parsing | Passed; not runtime/schema validation |
| Shell syntax checks | Passed |

A redundant frontend rebuild with `timeout 240 npm run build` exited 124 while transforming modules. The preceding clean `npm ci && npm run build` succeeded (Vite reported 5m 4s). This is a local timeout observation, not a successful repeat; CI allows ten minutes for installation/build.

Sanitized JUnit case names/results are retained in `docs/verification/unit-results.json`. Raw environment logs, absolute workspace paths and old generated artifacts are excluded. Local Gradle cache corruption was repaired outside the repository before successful builds; it did not require changing project dependencies.

## Docker-blocked, not passed

`backend:integrationTest` was actually attempted. Testcontainers failed suite initialization with “Could not find a valid Docker environment.” **Zero of the 32 integration methods executed.** This is one initialization failure, not 32 assertion failures. `docker compose up --build -d` failed because the Docker executable is absent; both fault scripts rejected the missing-Docker preflight.

GitHub CI must still execute migrations/PostgreSQL transaction races, Kafka delivery, worker crash/lease recovery, stale-result rejection, cancellation/retries, backend/scheduler restarts, Java/Python demos, all container startup/readiness paths and observability endpoints. No distributed correctness or production-readiness claim is made. Large load tests were deliberately not run; no benchmark numbers exist.

## Commands executed

The installed Gradle 8.14 launcher used Java 21. The following lists its exact task/options arguments with a portable `gradle` executable name; local tool/cache paths and environment-only JVM settings are intentionally omitted.

```sh
# Repository root (launcher used -p dagrion when invoked from its parent):
gradle --no-daemon :backend:test :sdk:java:test :backend:bootJar :workers:java:bootJar :backend:compileTestJava --rerun-tasks
# Successful compilation, 19 Java unit tests and JARs.
gradle --offline --no-daemon :backend:test :sdk:java:test :backend:bootJar :workers:java:bootJar :backend:integrationTest --rerun-tasks
# Same builds/unit tests passed; final integration task failed at Docker initialization.

PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v
PYTHONPATH=scripts python3 -m unittest discover -s scripts/tests -v
python3 -m compileall -q sdk/python/src workers/python scripts
python3 -m pip wheel --no-deps --no-build-isolation ./sdk/python -w ../.tools/wheels
bash -n scripts/load-matrix.sh scripts/profile-scheduler.sh infra/topics.sh
sh -n gradlew
javac -d ../.tools/tmp infra/Healthcheck.java

# dashboard/:
npm ci && npm run build
timeout 240 npm run build # redundant repeat: exit 124, as recorded above

# Repository root; environment-blocked:
docker compose up --build -d
python3 scripts/failure-injection.py
python3 scripts/verify-stack.py
```

Configuration parsing used `yaml.safe_load` for source YAML and `json.loads` for Grafana JSON. Java edits were formatted with google-java-format. Both Flyway migrations were byte-compared with the Pass 2 archive and remain unchanged. Archive integrity uses `zipfile.testzip()`; the archive contains source, lockfile, build/container configuration, tests and documentation, not downloaded dependencies or binaries.

## Changes and remaining limitations

- CI pins runtimes, has bounded jobs/steps, waits for service/HTTP/worker readiness, runs both Python demos, retains failure diagnostics and always attempts bounded cleanup. Integration failures remain fatal.
- Backend/scheduler have a Java HTTP health probe; dependent services wait for backend health. Observability readiness uses real HTTP endpoints. Grafana requires its generated mounted secret file.
- Integration fixtures clear outbox/quarantine state, serialize independent test cases, bound startup/test duration and isolate wide-workflow result contention from accidental fixture lease expiry. Tests still create real concurrent scheduler threads.
- Fault verification uses persisted attempt timestamps for parallelism rather than requiring a narrow live-state observation. Recovery timing ends at the replacement claim before separately checking stale-worker detection. HTTP/subprocess failures propagate.
- SDK fixes cover buffered Kafka records arriving while at capacity, Python shutdown dictionary mutation, producer-startup consumer cleanup, bounded Java error payloads and interrupted Java shutdown cleanup. Ownership, session fencing and database result acknowledgement contracts remain unchanged.
- Load output is ignored by default, starts timing after observed fleet readiness, records actual starting worker count, and bounds cleanup commands. SQL profiling stops on SQL errors and has statement/lock deadlines.

Known limitations remain: at-least-once execution, cooperative cancellation, shared fleet credentials, per-workflow result serialization/hot-workflow contention, single-broker development Kafka, history-scanning metrics and sequential per-worker lease maintenance. Slow maintenance at high concurrency can expire leases; fencing prevents stale database writes but cannot undo external effects. Poll/claim/commit failures may restart workers rather than recover entirely in process. These are explicit limits, not hidden CI passes.

No executed unit test remains failing. Docker-backed runtime validation is the material unresolved verification gap. Stop here; Pass 3 is not included.
