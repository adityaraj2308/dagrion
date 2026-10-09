# Performance-pass benchmark procedure

This pass has **no newly measured distributed throughput, latency or scaling results**.
The supplied handoff describes a previously green correctness CI and a completed large
20-worker run; those runs were not reproduced here. Historical scheduling latency is
invalid and must not be used. New runs require migration V3 and a fresh benchmark project.

## Workload and runs

Every matrix cell uses the same shape: 10 independent, zero-delay `BenchmarkTask` roots,
`delayMs:0`, workflow concurrency 100, 16 HTTP submission threads, and 32 handler slots
per load-worker. Retries retain the existing three-attempt policy. Worker counts are
1, 5 and 20. Smoke uses 100 workflows; intermediate uses 1,000 workflows (10,000 logical
tasks); optional final-large uses 10,000 workflows (100,000 logical tasks).

The task topic and result topic each retain six partitions. Thus at most six consumers
can actively consume the benchmark task topic even with 20 registered workers. Replica
count is not active-consumer count. This is a remaining scaling limit, not a measured
speedup. Preserve the same partition count across baseline/candidate comparisons.

Use disposable Compose stacks. Each invocation creates a distinct project but retained
historical rows still affect performance. For controlled comparisons, use separate clean
volumes and identical hardware for every cell. The local matrix script does not erase
volumes, so its sequential cells are not clean-state comparisons.

```sh
python3 scripts/init-env.py
docker compose -f compose.yml -f infra/compose.load.yml up --build -d
python3 scripts/verify_stack_ready.py
python3 scripts/load-test.py --workflows 100 --tasks 10 --workers 1 \
  --timeout 600 --stall-timeout 300 --output benchmark-results/smoke.json
bash scripts/load-matrix.sh # intermediate 1/5/20; 3,600s workload deadline per cell
WORKFLOWS=10000 TIMEOUT=14400 bash scripts/load-matrix.sh # explicit large selection
```

GitHub Actions `Dagrion Benchmarks` is `workflow_dispatch` only. It runs smoke, then three
independent intermediate jobs with fresh runners/volumes. Select `final_large=true` to
run the large 1/5/20 matrix after intermediate succeeds. Workload deadlines are 10 minutes,
60 minutes and 4 hours respectively. Jobs allow bounded build/cleanup overhead; stalls
fail after 300 seconds without meaningful progress even before the total deadline.

## Measurement definitions

| JSON field | Definition / samples |
|---|---|
| `submitted` | Completed HTTP submission calls, including errors; not requested or created workflows. |
| `requests_started` | Calls scheduled into a bounded executor queue; some may be cancelled or unresolved on failure. |
| `submission_errors` / `submission_error_rate` | Failed completed HTTP calls / all completed calls; null if none completed. Ambiguous HTTP failures are errors even if the DB committed. |
| `submission_seconds` | Python monotonic interval from first batch scheduling to all submission futures collected; absent on interrupted submission. |
| `submission_requests_per_second` | Completed HTTP calls / submission interval; includes errors. |
| `submission_latency_seconds` | Client monotonic request start to response/error, including errors. Nearest-rank p50/p95/p99. |
| `elapsed_seconds` | First batch scheduling to the SQL completion observation (or failure snapshot). Excludes stack/fleet startup and teardown; includes observation delay. |
| `workflow_completions_per_second` | Observed successful workflows / elapsed interval. |
| `task_completions_per_second` | Observed successful logical `task_run` rows / elapsed interval. Retries do not inflate completed tasks. |
| `observed.runs_terminal` | All non-RUNNING workflows, including FAILED and CANCELLED. Terminal alone is not success. |
| `attempt_metrics.scheduling_latency_seconds` | `task_attempt.dispatched_at - eligible_at`, in DB seconds, over **all attempts** in this project. Eligibility is the captured task `available_at`, after dependencies have been recognized and any task delay/retry backoff applied. This is ready/due-to-dispatch-insert time, not Kafka delivery or initial scheduler backlog. |
| `workflow_metrics.initial_scheduling_latency_seconds` | Earliest attempt dispatch minus `greatest(workflow_run.created_at, scheduled_at)`, per workflow with a dispatch. Captures initial scheduler backlog for this zero-delay independent-root workload; for delayed roots it also includes configured task delay. |
| `attempt_metrics.dispatch_to_claim_seconds` | Accepted claim time (`started_at`) minus dispatch insertion, for attempts with a claim. Includes scheduler commit, outbox/Kafka and worker claim overhead. It is not handler-only time. |
| `recovery_time_seconds` | Null: no crash is injected. Run the separate fault/recovery scripts. |

DB percentiles use PostgreSQL continuous interpolation, unlike client nearest-rank
percentiles. Counts (`attempts`, `scheduling_samples`, `missing_eligible`, `claim_samples`,
`first_dispatch_samples`) make missing/censored data visible. Incomplete/unclaimed attempts
have no claim duration. The report counts negative intervals and invalid timestamp ordering,
retains the raw computed aggregates, and fails instead of clamping, taking absolute values,
or silently discarding bad samples. Historical times are not rewritten.

`complete:true` requires exactly the requested successful workflows and logical tasks,
zero submission errors, complete scheduling samples, and valid ordering. Reaching terminal
states is insufficient. The SQL sampling interval (default 10s) adds completion observation
lag and query overhead; it is identical across worker counts. Benchmark checks and SQL
subprocesses have deadlines. Physical DB clock adjustments can still break wall-clock
ordering; these are detected, not hidden. HTTP intervals use Python monotonic time.

## Progress, failures and retained evidence

The harness flushes submitted/total, errors, terminal/total, tasks/expected, elapsed,
workflow/s and task/s. It atomically replaces partial JSON at every observation, before
executor shutdown, and before cleanup. The executor queue is bounded to twice submitters;
completed futures are consumed without input-order blocking. HTTP requests retain their
10s network timeout. Cleanup failure is recorded separately from workload success.

A high-water mark of successful HTTP responses, terminal workflows and successful tasks
resets stall detection. Error-only traffic, retries and heartbeats do not. Setup failures,
SQL failures, stalls and deadlines leave `complete:false` and a nonzero exit. Pending
submissions can still resolve during shutdown; compare `requests_started`, `submitted`
and durable counts. Partial reports are observations, not successful benchmark scores.

On failure, JSON includes task/attempt states, project schedule-queue count, global unsent
outbox and database wait classes when SQL remains reachable. Actions always uploads JSON
(including partial reports), Compose/load-worker logs, process state, container stats,
runner information, Kafka topic configuration and bounded query-plan output. A hard runner
kill can preserve only the latest checkpoint; no harness can guarantee final diagnostics
after an abrupt machine loss.

The benchmark override disables tracing on backend and scheduler (no unavailable OTLP
collector retries) and raises only the backend API limit. Observability services and normal
tracing configuration remain available outside this profile. The harness restores normal
backend/scheduler/worker configuration on exit; cleanup changes require a disposable stack.

## Evidence and profiling

Record commit/source checksum, OS/CPU/RAM/storage, Docker/runtime versions, DB/Kafka versions,
worker count and concurrency, partitions/replication, scheduler/backend replicas, workload,
payload, caches/history and observability configuration with every result. Actions writes
runner-info and topic descriptions; configuration and observed fleet size are in JSON.

```sh
bash scripts/profile-scheduler.sh
```

The profiler captures actual EXPLAIN ANALYZE/BUFFERS results for due scheduling, unsent outbox,
claim lookup, workflow active/completion reads, attempt lookup, dependencies and idempotency,
plus table/index statistics and wait classes. It has 10s statement/2s lock bounds and rolls
back its read locks. Run during representative load as well as afterwards. End-of-run
plans for empty queues or successful workflows do not demonstrate in-load behavior.

See `PERFORMANCE_NOTES.md` for the source-level audit and remaining limits. Compare the
original archive and this candidate on identical runners before claiming a speedup. Use
V3 event defaults on the baseline if comparing latency: pre-fix samples are not valid.
