# Verification of the release-fix source

See [FINAL_REPORT.md](FINAL_REPORT.md) for the exact file inventory and command results.

## PASS — executed for this candidate

- `npm --prefix dashboard test`: **35/35**.
- `npm --prefix dashboard run build`: TypeScript and Vite production build.
- `PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v`: **14/14**.
- `PYTHONPATH=scripts python3 -m unittest discover -s scripts/tests -v`: **19/19**.
- `python3 -m compileall -q sdk/python/src workers/python scripts`.
- Backend unit tests: **26/26**; Java SDK tests: **5/5**. Backend and Java-worker JAR builds passed.
- `python3 -m pip wheel --no-deps --no-build-isolation ./sdk/python -w <artifact-directory>`.

Component tests cover the preserved API-key polling/navigation isolation, contextual verification,
archive selection/restore, immutable draft copying, safe-deletion controls, full names, account
isolation, password policy, pending states and feedback. They are not browser/server acceptance.

## Maintainer-reported preceding runtime baseline

The uploaded candidate had a fresh Docker/PostgreSQL/Flyway startup (including V6), healthy
Kafka/backend/scheduler/workers/frontend, readiness PASS, full-name signup, empty accounts,
real Sha256Text execution/output, workers/metrics/dead letters, API-key lifecycle, archive/restore,
and verified password/current-session behavior. Those are owner-supplied results, not new runs.

## BLOCKED / NOT VERIFIED

Initial offline Java checks lacked dependencies. An online retry fetched them and compiled all
backend/test sources. Six Mockito tests initially failed because dynamic JVM attachment is
unavailable here; rerunning with Byte Buddy loaded at JVM startup passed all 26 backend unit
and 5 SDK tests. This was an environment-only Gradle init script, not a repository change.
Backend and Java-worker JARs and the overall Gradle build succeeded. The integration task was
attempted: four suite initialization errors occurred because Testcontainers found no Docker; no
PostgreSQL assertions ran. Docker/PostgreSQL executables and usable local
browser binaries are absent. Integration/migration tests therefore remain a separate blocked
gate. No live OAuth, SMTP delivery, browser screenshots or new benchmark measurements are claimed.

## Final local gate

```sh
./gradlew --no-daemon :backend:test :backend:integrationTest :sdk:java:test :backend:bootJar :workers:java:bootJar
python scripts/init-env.py
docker compose -f compose.yml -f compose.local-mail.yml up --build -d
python scripts/verify_stack_ready.py
```

Skip initialization if `.env` exists. Register at localhost:3000; read the real captured email at
localhost:8025; verify, then log in. Check invalid/expired/reused links, two-session password
change, archive selection/restore, definition metadata, unused deletion and used-version rejection.
Verify desktop/mobile layouts on the actual browser. Test V7 against a disposable fresh database
and an upgraded V6 copy; never remove real data to test startup. For failure injection/benchmarks
also include `-f compose.verification.yml` (see [local development](LOCAL_DEVELOPMENT.md)).
