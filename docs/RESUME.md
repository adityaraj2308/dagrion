# Resume material

Use only with the local-environment qualification. These three bullets describe implemented
mechanisms and the owner-verified final intermediate benchmark, not production adoption.

- Built Dagrion, a distributed workflow orchestration engine using Java 21, Spring Boot,
  PostgreSQL and Kafka, with durable DAG scheduling, transactional outbox delivery and
  Java/Python worker SDKs.
- Implemented at-least-once execution with worker leases, process-session and attempt fencing,
  database result receipts, idempotent submission and bounded retries to recover work across
  process failures while rejecting stale completions.
- Completed local 10,000-task benchmarks at 1, 5 and 20 workers, reaching **58.94 tasks/s**
  at 20 workers (**5.72×** the one-worker rate), with zero workflow failures, submission errors
  and invalid attempt timestamp ordering in the final matrix.

Evidence: [BENCHMARKS.md](../BENCHMARKS.md). Each intermediate run used 1,000 workflows ×
10 tasks; the matrix is not a single 30,000-task run. Scaling is sublinear. Exact local
hardware and raw run artifacts were not supplied with this handoff; retain those separately
before making environment-specific comparisons. No cloud deployment, uptime, users or
business-impact claims are supported by this evidence.
