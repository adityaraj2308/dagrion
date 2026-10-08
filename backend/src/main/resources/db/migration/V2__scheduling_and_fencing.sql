ALTER TABLE task_definition ADD COLUMN priority integer NOT NULL DEFAULT 0 CHECK(priority BETWEEN -100 AND 100);
ALTER TABLE task_definition ADD COLUMN delay_ms bigint NOT NULL DEFAULT 0 CHECK(delay_ms BETWEEN 0 AND 86400000);
ALTER TABLE task_definition ADD COLUMN jitter double precision NOT NULL DEFAULT 0.2 CHECK(jitter BETWEEN 0 AND 1);
ALTER TABLE workflow_run ADD COLUMN scheduled_at timestamptz NOT NULL DEFAULT clock_timestamp();
ALTER TABLE workflow_run ADD COLUMN deadline timestamptz;
ALTER TABLE workflow_run ADD COLUMN max_concurrency integer NOT NULL DEFAULT 16 CHECK(max_concurrency BETWEEN 1 AND 1000);
ALTER TABLE workflow_run ADD COLUMN timeout_seconds integer;
ALTER TABLE workflow_run ADD COLUMN parent_run_id uuid REFERENCES workflow_run(id);
ALTER TABLE task_run ADD COLUMN execution_count integer NOT NULL DEFAULT 0;
ALTER TABLE task_run ADD COLUMN ready_at timestamptz;
ALTER TABLE task_attempt ADD COLUMN session_id uuid;
ALTER TABLE task_attempt ADD COLUMN failure_kind varchar(32);
ALTER TABLE task_attempt ADD COLUMN result_received_at timestamptz;
ALTER TABLE worker ADD COLUMN session_id uuid NOT NULL DEFAULT gen_random_uuid();
CREATE TABLE schedule_queue (
 run_id uuid PRIMARY KEY REFERENCES workflow_run(id), due_at timestamptz NOT NULL
);
CREATE INDEX schedule_queue_due ON schedule_queue(due_at,run_id);
INSERT INTO schedule_queue SELECT id,clock_timestamp() FROM workflow_run WHERE status='RUNNING';
CREATE INDEX task_run_active_run ON task_run(run_id,lease_until) WHERE status IN ('DISPATCHED','RUNNING');
CREATE INDEX task_event_task ON task_event(task_run_id,id);
CREATE INDEX api_key_project ON api_key(project_id);
CREATE TABLE rejected_result (
 topic text NOT NULL, partition_id integer NOT NULL, message_offset bigint NOT NULL,
 payload_hash char(64) NOT NULL, reason varchar(200) NOT NULL,
 received_at timestamptz NOT NULL DEFAULT clock_timestamp(), PRIMARY KEY(topic,partition_id,message_offset)
);
CREATE TABLE workflow_schedule (
 id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES project(id), version_id uuid NOT NULL REFERENCES workflow_version(id),
 input jsonb NOT NULL, interval_seconds integer NOT NULL CHECK(interval_seconds BETWEEN 10 AND 31536000),
 next_fire_at timestamptz NOT NULL, enabled boolean NOT NULL DEFAULT true,
 timeout_seconds integer NOT NULL DEFAULT 3600, max_concurrency integer NOT NULL DEFAULT 16,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX workflow_schedule_due ON workflow_schedule(next_fire_at) WHERE enabled;
-- Retain historical execution usage when upgrading a live Pass 1 database.
UPDATE task_run t SET execution_count=(SELECT count(*) FROM task_attempt a WHERE a.task_run_id=t.id AND a.started_at IS NOT NULL);

UPDATE workflow_run SET deadline=scheduled_at+interval '1 hour',timeout_seconds=3600 WHERE deadline IS NULL;
CREATE INDEX outbox_task_latest ON outbox(message_key,id DESC);

ALTER TABLE task_attempt ADD COLUMN eligible_at timestamptz;
CREATE INDEX task_attempt_finished ON task_attempt(finished_at) WHERE finished_at IS NOT NULL;
