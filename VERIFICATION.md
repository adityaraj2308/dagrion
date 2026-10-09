# Performance-pass verification — 2026-10-09

This is a candidate performance/measurement patch over the attached existing repository.
**Distributed acceptance is not yet verified. No speedup or new throughput figure is claimed.**
The supplied handoff reports green baseline GitHub correctness CI; that status does not prove
these new Java/SQL changes pass. Current machine-readable verification is recorded in
`docs/verification/performance-pass.json`. The older `docs/verification/unit-results.json` is historical
baseline evidence and is not a result from this pass.

## Actually executed in this pass

| Check | Result |
|---|---|
| Python SDK tests | 14 passed |
| Script tests | 14 passed: 4 existing readiness tests + 10 benchmark tests |
| Python compileall | Passed for SDK, workers and scripts |
| Python wheel | Built `dagrion_sdk-0.2.0-py3-none-any.whl` with installed build tools, no dependency downloads |
| Shell syntax | Passed for matrix/profiler/topics scripts and Gradle bootstrap |
| YAML parsing | Benchmark workflow and benchmark Compose override parsed; matrix structure checked. Parsing is not GitHub/Compose runtime validation. |
| Benchmark missing-Docker preflight | Exited 1, zero submissions; saved partial JSON with the failure. Not a smoke benchmark execution. |
| Frontend dependency install | Blocked: offline npm cache lacks locked packages (`ENOTCACHED`); production build not reached |
| Java availability | Launcher failed loading `libjli.so`; Gradle command absent |
| Docker/PostgreSQL availability | Docker and psql commands absent |

Local runner: Linux x86_64 kernel 6.18.44, Python 3.12.14. There is no benchmark hardware
record because no engine was started. Do not substitute this host for future GitHub runner
specifications. The Actions workflow records CPU/RAM/disk/Docker/commit and topic configuration
for each actual cell.

Commands actually used (repository root unless indicated):

```sh
PYTHONPATH=sdk/python/src python3 -m unittest discover -s sdk/python/tests -v
PYTHONPATH=scripts python3 -m unittest discover -s scripts/tests -v
python3 -m compileall -q sdk/python/src workers/python scripts
python3 -m pip wheel --no-deps --no-build-isolation ./sdk/python -w ../verification/wheels
bash -n scripts/load-matrix.sh scripts/profile-scheduler.sh infra/topics.sh
sh -n gradlew
java -version
# dashboard/: fails because dependencies are not available offline
npm ci --offline --ignore-scripts --cache ../../npm-cache
# exits 1 with a partial JSON; no Docker means no submitted workflows
python3 scripts/load-test.py --workflows 100 --tasks 10 --workers 1 \
  --output ../verification/docker-unavailable.json
```

Benchmark unit tests simulate a stack for successful/invalid-timestamp reporting. They do
not execute Kafka, PostgreSQL, workers or any actual workload. Existing Python negative-case
SDK tests intentionally log handler/heartbeat exceptions while passing their assertions.

## New regression coverage awaiting Java/DB execution

- Real PostgreSQL old-transaction timestamp ordering across readiness, dispatch, claim and result.
- Independent project submission keys proceed while a sibling transaction stays open; existing
  same-key idempotency/payload conflicts and schedule/replay tests remain.
- Outbox queues the batch before waiting, only marks after acknowledgement, and aborts marking
  on failed acknowledgement. Unit mocks do not prove crash recovery; fault CI remains necessary.
- Immediate Java result publication retains capacity/result until receipt maintenance, including
  an immediate producer failure. Existing distributed receipt/fencing/failure tests remain.
- All pre-existing integration test methods and source files are retained. V1/V2 migrations are
  unchanged; V3 adds event clock defaults and the claim lookup index.

## Required GitHub verification

1. Apply the candidate to the existing repository on a branch and let `.github/workflows/ci.yml`
   run (push/pull_request; no trigger or correctness gate was weakened).
2. CI must execute Java 21 / Gradle 8.14 tasks:

   ```sh
   gradle --no-daemon --stacktrace :sdk:java:test :backend:test :backend:integrationTest \
     :backend:bootJar :workers:java:bootJar
   ```

   Inspect both new and existing test results. Also run the existing frontend build, Python
   tests/wheel/compile, Compose readiness, failure-injection and ML/video demos in that workflow.
3. After correctness passes, manually run `Dagrion Benchmarks` on the candidate branch with
   `final_large=false`. Require smoke and **all** intermediate 1/5/20 cells to succeed; inspect
   JSON workload counts, zero timestamp anomalies, logs, runner info and query plans.
4. Repeat on equivalent clean runners for before/after measurements. Preserve workload shape,
   partitions, concurrency and resource limits; apply the clock fix to the baseline for valid
   latency comparisons. The unchanged original throughput baseline can be compared only with
   compatible workload/environment records.
5. Select `final_large=true` only when the intermediate evidence is satisfactory. This retains
   the optional 10,000-workflow/10-task matrix. A timeout/stall is a failure with partial data,
   never evidence of success.

Example manual CLI triggers after committing/pushing to your existing remote:

```sh
gh workflow run benchmark.yml --ref <candidate-branch> -f final_large=false
# After reviewing correctness and intermediate results:
gh workflow run benchmark.yml --ref <candidate-branch> -f final_large=true
```

No GitHub workflow was triggered from this environment. Backend unit/integration tests,
Java SDK tests/builds, frontend build, Compose, failure injection, smoke and both scaling
matrices remain unexecuted for this candidate. See `PERFORMANCE_NOTES.md` for remaining
bottlenecks and `BENCHMARKS.md` for metric definitions, deadlines and artifact contents.
