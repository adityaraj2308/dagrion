-- Archiving a project leaves historical data and active runs intact, but blocks new work.
CREATE FUNCTION require_active_project() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  PERFORM id FROM project WHERE id=NEW.project_id AND archived_at IS NULL FOR SHARE;
  IF NOT FOUND THEN RAISE EXCEPTION 'Project is archived or missing' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER active_run_project BEFORE INSERT ON workflow_run FOR EACH ROW EXECUTE FUNCTION require_active_project();
CREATE TRIGGER active_definition_project BEFORE INSERT ON workflow_definition FOR EACH ROW EXECUTE FUNCTION require_active_project();
CREATE TRIGGER active_schedule_project BEFORE INSERT ON workflow_schedule FOR EACH ROW EXECUTE FUNCTION require_active_project();
