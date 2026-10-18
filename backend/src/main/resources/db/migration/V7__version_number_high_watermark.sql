-- Deleting unused versions must never reuse their published version numbers.
ALTER TABLE workflow_definition ADD COLUMN last_version integer NOT NULL DEFAULT 0;
UPDATE workflow_definition d SET last_version = coalesce(
  (SELECT max(v.version) FROM workflow_version v WHERE v.definition_id=d.id), 0);
