-- Nullable for pre-existing and OAuth accounts; registration/profile validate new values.
ALTER TABLE app_user ADD COLUMN full_name varchar(120);
