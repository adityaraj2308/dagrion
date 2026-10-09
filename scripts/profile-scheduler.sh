#!/usr/bin/env bash
set -euo pipefail
mkdir -p benchmark-results
docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U dagrion -d dagrion > benchmark-results/scheduler-plans.txt <<'SQL'
	iming on
BEGIN;
-- Old work discovery: visits every active workflow regardless of next eligible work.
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT id FROM workflow_run WHERE status='RUNNING' ORDER BY created_at;
-- New work discovery: indexed due work, skipped contested workflows, one bounded claim.
EXPLAIN (ANALYZE,BUFFERS,FORMAT JSON)
SELECT r.* FROM schedule_queue q JOIN workflow_run r ON r.id=q.run_id
WHERE q.due_at<=statement_timestamp() ORDER BY q.due_at,q.run_id
LIMIT 1 FOR UPDATE OF r SKIP LOCKED;
SELECT wait_event_type,wait_event,count(*) FROM pg_stat_activity
WHERE datname=current_database() GROUP BY 1,2;
ROLLBACK;
SQL
