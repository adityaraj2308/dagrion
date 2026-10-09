-- Event times must describe the operation, not the start of its transaction.
-- Historical samples are intentionally not rewritten: their timing is unrecoverable.
ALTER TABLE workflow_run ALTER COLUMN created_at SET DEFAULT clock_timestamp();
ALTER TABLE task_run ALTER COLUMN created_at SET DEFAULT clock_timestamp();
ALTER TABLE task_run ALTER COLUMN available_at SET DEFAULT clock_timestamp();
ALTER TABLE task_attempt ALTER COLUMN dispatched_at SET DEFAULT clock_timestamp();
ALTER TABLE task_event ALTER COLUMN occurred_at SET DEFAULT clock_timestamp();
ALTER TABLE outbox ALTER COLUMN created_at SET DEFAULT clock_timestamp();
ALTER TABLE worker ALTER COLUMN registered_at SET DEFAULT clock_timestamp();
ALTER TABLE worker ALTER COLUMN last_heartbeat SET DEFAULT clock_timestamp();
ALTER TABLE worker_heartbeat ALTER COLUMN received_at SET DEFAULT clock_timestamp();

-- Claim and lease-queue updates select by current_attempt. The FK does not index
-- its referencing column; without this index each claim scans historical tasks.
CREATE INDEX task_run_current_attempt ON task_run(current_attempt) WHERE current_attempt IS NOT NULL;
