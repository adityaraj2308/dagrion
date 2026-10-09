#!/usr/bin/env bash
set -euo pipefail
mkdir -p benchmark-results
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U dagrion -d dagrion > benchmark-results/scheduler-plans.txt <<'SQL'
\timing on
BEGIN;
SET LOCAL statement_timeout='10s';
SET LOCAL lock_timeout='2s';
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT r.* FROM schedule_queue q JOIN workflow_run r ON r.id=q.run_id
WHERE q.due_at<=statement_timestamp() ORDER BY q.due_at,q.run_id
LIMIT 1 FOR UPDATE OF r SKIP LOCKED;
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT * FROM outbox WHERE sent_at IS NULL ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED;
-- Actual plans for a recent run/attempt when present; no fabricated test data.
SELECT EXISTS(SELECT 1 FROM task_run WHERE current_attempt IS NOT NULL) AS has_attempt \gset
\if :has_attempt
SELECT t.run_id, t.current_attempt AS attempt, r.version_id, r.project_id
FROM task_run t JOIN workflow_run r ON r.id=t.run_id
WHERE t.current_attempt IS NOT NULL ORDER BY r.created_at DESC LIMIT 1 \gset
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT * FROM task_run WHERE current_attempt=:'attempt'::uuid;
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT count(*) FROM task_run WHERE run_id=:'run_id'::uuid AND status IN ('DISPATCHED','RUNNING');
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT status FROM task_run WHERE run_id=:'run_id'::uuid;
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT * FROM task_attempt WHERE task_run_id IN (SELECT id FROM task_run WHERE run_id=:'run_id'::uuid);
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT t.id FROM task_run t JOIN task_definition d ON d.version_id=:'version_id'::uuid AND d.task_key=t.task_key
WHERE t.run_id=:'run_id'::uuid AND t.status='PENDING' AND NOT EXISTS (
  SELECT 1 FROM dependency dep JOIN task_run parent ON parent.run_id=t.run_id AND parent.task_key=dep.depends_on
  WHERE dep.version_id=d.version_id AND dep.task_key=t.task_key AND parent.status<>'SUCCEEDED');
SELECT key AS submission_key FROM idempotency_key WHERE project_id=:'project_id'::uuid LIMIT 1 \gset
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT run_id,request_hash FROM idempotency_key WHERE project_id=:'project_id'::uuid AND key=:'submission_key';
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT t.run_id FROM task_attempt a JOIN task_run t ON t.id=a.task_run_id WHERE a.id=:'attempt'::uuid;
\endif
SELECT indexname,indexdef FROM pg_indexes WHERE schemaname='public' ORDER BY tablename,indexname;
SELECT relname,seq_scan,seq_tup_read,idx_scan,n_tup_ins,n_tup_upd,n_dead_tup
FROM pg_stat_user_tables ORDER BY seq_tup_read DESC;
SELECT wait_event_type,wait_event,count(*) FROM pg_stat_activity
WHERE datname=current_database() GROUP BY 1,2;
ROLLBACK;
SQL
