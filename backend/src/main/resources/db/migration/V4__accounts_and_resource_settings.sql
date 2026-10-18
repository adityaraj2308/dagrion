ALTER TABLE app_user ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE app_user ADD COLUMN email_verified boolean NOT NULL DEFAULT false;
CREATE TABLE auth_session (
 id uuid PRIMARY KEY, user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
 expires_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX auth_session_user ON auth_session(user_id);
CREATE TABLE account_token (
 token_hash char(64) PRIMARY KEY, user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
 purpose varchar(16) NOT NULL CHECK(purpose IN ('RESET','VERIFY','LOGIN')),
 expires_at timestamptz NOT NULL
);
CREATE INDEX account_token_user ON account_token(user_id);
CREATE TABLE oauth_identity (
 provider varchar(16) NOT NULL, subject varchar(255) NOT NULL,
 user_id uuid NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
 PRIMARY KEY(provider,subject)
);
ALTER TABLE project ADD COLUMN archived_at timestamptz;
ALTER TABLE workflow_version ADD COLUMN archived_at timestamptz;
ALTER TABLE api_key ADD COLUMN last_used_at timestamptz;
