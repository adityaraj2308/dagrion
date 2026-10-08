CREATE TABLE app_user (
 id uuid PRIMARY KEY, email varchar(254) UNIQUE NOT NULL, password_hash text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE project (
 id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES app_user(id), name varchar(120) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX project_owner ON project(owner_id);
CREATE TABLE api_key (
 id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES project(id), name varchar(120) NOT NULL,
 key_hash char(64) UNIQUE NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), revoked_at timestamptz
);
CREATE TABLE workflow_definition (
 id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES project(id), name varchar(120) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(project_id,name)
);
CREATE TABLE workflow_version (
 id uuid PRIMARY KEY, definition_id uuid NOT NULL REFERENCES workflow_definition(id), version integer NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(definition_id,version)
);
CREATE TABLE task_definition (
 version_id uuid NOT NULL REFERENCES workflow_version(id), task_key varchar(80) NOT NULL,
 type varchar(80) NOT NULL, max_attempts integer NOT NULL CHECK(max_attempts BETWEEN 1 AND 20),
 initial_delay_ms bigint NOT NULL CHECK(initial_delay_ms>=100), multiplier double precision NOT NULL CHECK(multiplier>=1),
 max_delay_ms bigint NOT NULL CHECK(max_delay_ms>=initial_delay_ms), timeout_seconds integer NOT NULL CHECK(timeout_seconds BETWEEN 1 AND 3600),
 PRIMARY KEY(version_id,task_key)
);
CREATE TABLE dependency (
 version_id uuid NOT NULL, task_key varchar(80) NOT NULL, depends_on varchar(80) NOT NULL,
 PRIMARY KEY(version_id,task_key,depends_on), CHECK(task_key<>depends_on),
 FOREIGN KEY(version_id,task_key) REFERENCES task_definition(version_id,task_key),
 FOREIGN KEY(version_id,depends_on) REFERENCES task_definition(version_id,task_key)
);
CREATE TABLE workflow_run (
 id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES project(id), version_id uuid NOT NULL REFERENCES workflow_version(id),
 status varchar(20) NOT NULL CHECK(status IN ('RUNNING','SUCCEEDED','FAILED','CANCELLED')),
 input jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), finished_at timestamptz
);
CREATE INDEX workflow_run_project ON workflow_run(project_id,created_at DESC);
CREATE TABLE idempotency_key (
 project_id uuid NOT NULL REFERENCES project(id), key varchar(200) NOT NULL, request_hash char(64) NOT NULL,
 run_id uuid NOT NULL REFERENCES workflow_run(id), created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(project_id,key)
);
CREATE TABLE worker (
 id varchar(120) PRIMARY KEY, supported_types jsonb NOT NULL, status varchar(20) NOT NULL,
 registered_at timestamptz NOT NULL DEFAULT now(), last_heartbeat timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE worker_heartbeat (
 worker_id varchar(120) PRIMARY KEY REFERENCES worker(id), received_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE task_run (
 id uuid PRIMARY KEY, run_id uuid NOT NULL REFERENCES workflow_run(id), task_key varchar(80) NOT NULL,
 status varchar(20) NOT NULL CHECK(status IN ('PENDING','READY','DISPATCHED','RUNNING','SUCCEEDED','FAILED','RETRY_WAIT','TIMED_OUT','CANCELLED','DEAD_LETTERED')),
 attempt_count integer NOT NULL DEFAULT 0, current_attempt uuid, available_at timestamptz NOT NULL DEFAULT now(),
 lease_until timestamptz, deadline timestamptz, output jsonb, error text, created_at timestamptz NOT NULL DEFAULT now(),
 finished_at timestamptz, UNIQUE(run_id,task_key)
);
CREATE INDEX task_run_due ON task_run(status,available_at);
CREATE INDEX task_run_lease ON task_run(lease_until) WHERE status IN ('DISPATCHED','RUNNING');
CREATE TABLE task_attempt (
 id uuid PRIMARY KEY, task_run_id uuid NOT NULL REFERENCES task_run(id), number integer NOT NULL,
 worker_id varchar(120) REFERENCES worker(id), status varchar(20) NOT NULL,
 dispatched_at timestamptz NOT NULL DEFAULT now(), started_at timestamptz, finished_at timestamptz,
 output jsonb, error text, UNIQUE(task_run_id,number)
);
ALTER TABLE task_run ADD CONSTRAINT current_attempt_fk FOREIGN KEY(current_attempt) REFERENCES task_attempt(id);
CREATE TABLE task_event (
 id bigserial PRIMARY KEY, task_run_id uuid NOT NULL REFERENCES task_run(id), from_state varchar(20) NOT NULL,
 to_state varchar(20) NOT NULL, occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE outbox (
 id bigserial PRIMARY KEY, topic text NOT NULL, message_key text NOT NULL, payload jsonb NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), sent_at timestamptz
);
CREATE INDEX outbox_unsent ON outbox(id) WHERE sent_at IS NULL;
