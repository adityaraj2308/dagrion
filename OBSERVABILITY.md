# Observability

## Start and access

```sh
python3 scripts/init-observability.py
docker compose --profile observability up -d --build
```

Prometheus scrapes backend `/actuator/prometheus` using a dedicated generated token. It does not reuse the fleet execution secret. Grafana provisions Prometheus and Tempo data sources and the Dagrion dashboard. The local Grafana password comes from `.env`; no default password is committed. Services bind host interfaces only on loopback. Production must add authenticated/TLS access and durable retention.

## Metrics

Metrics are **database-derived gauges**, refreshed globally every 30 seconds. They cover retained history and survive process restarts. Scrape one backend or use `max` across replicas: summing identical database snapshots double-counts. They are not monotonic Micrometer counters and should not be treated as per-process execution events.

| Metric | Meaning |
|---|---|
| `dagrion_workflows_started` | retained runs |
| `dagrion_workflows_succeeded`, `dagrion_workflows_failed` | terminal runs |
| `dagrion_tasks_dispatched`, `dagrion_tasks_completed`, `dagrion_tasks_failed` | attempt identities and accepted success/failure outcomes |
| `dagrion_retries` | claimed executions beyond the first |
| `dagrion_dead_letters` | logical tasks exhausted or non-retryable |
| `dagrion_active_workers` | online, fresh workers |
| `dagrion_lease_expirations` | timed-out claimed attempts (lease or execution timeout) |
| `dagrion_due_workflows`, `dagrion_pending_outbox` | backlog |
| `dagrion_rejected_results` | durable malformed-result quarantine |
| `dagrion_scheduling_latency_seconds{quantile}` | eligible → dispatched, p50/p95/p99 |
| `dagrion_queue_latency_seconds{quantile}` | dispatched → claimed |
| `dagrion_execution_latency_seconds{quantile}` | claimed → terminal attempt |

Quantile labels are a fixed set (`0.5`,`0.95`,`0.99`); no workflow/task/worker/user IDs become metric labels. Empty latency samples yield JSON null and Prometheus NaN; the dashboard shows “No samples”, distinct from measured zero. Project metrics include `<stage>_samples` and `<stage>_negative_samples`; historical negative intervals remain visible rather than being clamped. These additional counts are project API fields, not additional exported Prometheus gauges. Scheduling excludes intentional delay by using attempt `eligible_at`; old migrated attempts without that field are excluded from its distribution. Queue latency includes infrastructure redispatch wait because the original unclaimed attempt is retained.

The project dashboard uses an authorized project-scoped aggregate endpoint. Global Prometheus collection and project metrics aggregate retained SQL history, so large installations need time windows, rollups/retention or a replica. The current collector performs several aggregate queries per snapshot; account for that cost during benchmarks. No unbounded tag cardinality, but **data-retention/query cost remains a limitation**. Do not read these all-history percentiles as last-minute latency.

## Logs and traces

Backend Spring Boot logs are structured ECS JSON with service/thread/error context and Micrometer trace correlation when available. The Java example worker uses a Logback JSON encoder; the Python example emits JSON records. SQL parameters, bearer tokens and API keys are not deliberately logged. Handler errors may contain application data; sanitize integration errors appropriately.

Micrometer's OpenTelemetry bridge and OTLP exporter send sampled traces to the Collector, then Tempo. `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` defaults to the Compose collector; `TRACING_SAMPLE_RATE` defaults to 0.1. Spring HTTP instrumentation and backend Kafka observation are enabled. The generic SDKs do not yet create handler spans or propagate full workflow lineage across raw Kafka clients, so **this is partial tracing**, not a claimed end-to-end workflow trace. Use application instrumentation for external provider calls.

The base stack does not start the collector profile; either enable observability or explicitly
set `MANAGEMENT_TRACING_ENABLED=false` on both backend and scheduler. The benchmark override
already disables tracing on both, preserving normal observability configuration.

Suggested alerts: growing due/outbox backlog, no active capable workers, increasing dead letters/lease expirations, rejected result growth, elevated DB lock wait, and p95/p99 latency changes. Establish thresholds from real baselines rather than shipping invented SLOs.

Primary configuration references: [Spring observability](https://docs.spring.io/spring-boot/3.5/reference/actuator/observability.html), [Spring tracing](https://docs.spring.io/spring-boot/3.4/reference/actuator/tracing.html).


## Console and interpretation

The console marks failed metric fetches and retains the previous observation with a stale
warning. It does not show a fabricated “healthy” status from successful authentication.
Workflow overview counts cover the latest 100 runs; the metrics page covers retained history.
Worker ONLINE is a recorded heartbeat state, not proof of task-topic partition assignment.

Claim-to-terminal attempt latency includes handler work, result transport and DB acceptance.
Initial scheduler backlog is not included in eligible-to-dispatch and is separately reported
by the benchmark harness. Grafana's provisioned panels should tolerate gaps/NaN for no samples;
this changed presentation still needs live dashboard verification on the candidate.

## Account/product observations

The project metrics API now includes `workflows_cancelled`; counts reflect retained data and may
decrease after explicit project deletion. User-facing worker lists only include workers observed
on that user's tasks; operator Prometheus remains installation-wide behind its separate token.
Do not use account email, reset tokens, JWTs, provider tokens or API keys as metric labels or log
fields. Authentication delivery failures are sanitized and are not proof of successful email
arrival. Provider deliverability must be checked through the configured provider.
