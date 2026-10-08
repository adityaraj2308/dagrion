# Reproducible benchmarks — no published numbers

No distributed throughput, latency, recovery or scalability measurements were executed in the delivery environment without Docker. This file is a procedure, not a performance claim.

## Workload

`load-test.py` is a Python standard-library HTTP load generator equivalent in purpose to k6. Defaults: 10,000 idempotent workflow submissions, 10 independent `BenchmarkTask` tasks each (100,000 intended logical executions), 16 submission threads. It records submission request latency/error rate, created/succeeded/failed runs, actual task completions, wall-clock rates, and SQL-derived p50/p95/p99 scheduling latency. A partial run is marked `complete:false` and exits nonzero; requested execution count is never substituted for observed completions.

The runner stops the two default Java workers, starts exactly 1/5/20 `load-worker` replicas with unique generated IDs and 32 handler slots each, applies the benchmark-only rate-limit override, and restores the normal workers/backend on exit. Run only on the disposable local stack. It does not reset or delete user data; each workload has its own project, but retained data can affect later runs. Repeat from separately provisioned clean volumes if you need comparable cold-state measurements.

```sh
# Smoke check first:
python3 scripts/load-test.py --workflows 100 --tasks 10 --workers 1 --output smoke.json
# Full matrix (large; defaults allow up to 24 hours):
bash scripts/load-matrix.sh
```

The single `BenchmarkTask` topic has six partitions by default. At twenty worker processes, some consumers can be idle; this is deliberately documented rather than interpreting replica count as throughput. Change topic partitions explicitly and record that change when measuring a different topology. Result receipt polling, serialization and per-worker slots can dominate no-op handlers.

Report host CPU/RAM/storage, Docker resource limits, PostgreSQL/Kafka versions and settings, topic partitions/replication, scheduler/backend replica counts, worker concurrency, git/source checksum, warm/cold caches, task payload/duration, and observability settings. Keep raw JSON and logs with these parameters. Do not compare runs with different hidden configurations.

## Scheduler query and lock profiling

```sh
bash scripts/profile-scheduler.sh
```

This captures real query plans/buffers/timing for the former active-run scan and current indexed due-work selection, plus observed wait classes. Run with many future/idle workflows and with heavily due workloads; an empty database proves little. `statement_timestamp()` provides a stable range bound for due-work selection; mutations and lease validity use current database time. Verify actual planner/index behavior on representative data rather than assuming an index alone guarantees an ideal plan.

Code analysis identifies removed N+1 reads: dependency eligibility is one set-based query and parent outputs are loaded once per workflow batch. State/attempt/outbox writes remain proportional to work. A wide-workflow concurrency test races 50 sibling claims and results; multi-scheduler tests race four threads across 32 workflows and two scheduler objects on the same queue. These are correctness tests, not measured throughput benchmarks.

Compare the retained Pass 1 artifact against Pass 2 on identical resources for a true before/after throughput result. The SQL script compares discovery plans only, not the full old/new engines. Wide-workflow result/cancellation lock contention and project-level start serialization remain expected bottlenecks.

## Recovery time and faults

```sh
python3 scripts/verify-stack.py
python3 scripts/failure-injection.py
```

The recovery script prints an observed `worker_recovery_seconds` from abrupt worker stop until another worker's claim is observed. Polling adds observation granularity; the separate offline assertion no longer delays the recovery measurement; it is not a nanosecond-accurate lease expiry measurement. The throughput report leaves recovery time `null` because it does not inject a crash. Do not fill that field with a guess.

Fault coverage: duplicate dispatch/results, malformed result quarantine, scheduler stop/start, slow task deadline, exhausted retries, stale completion, worker disappearance, lease expiry, replacement worker, backend restart, temporary application failure, cancellation, parallel roots and dependency ordering. Testcontainers adds deterministic timestamp manipulation and transaction races. Delivery verification reports which scenarios actually ran.

Pre-CI harness changes: output defaults to ignored `benchmark-results/latest.json`; the requested load fleet must have live heartbeats before timing begins, and the observed worker count is recorded. Startup is excluded from measured submission/execution time. The SQL profiler fails on SQL errors and bounds statement/lock waits. No large workload was run during hardening.
