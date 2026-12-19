-- Preserve the lifecycle of an upstream attempt so a worker crash cannot make an
-- already-submitted request look like a normal provider failure.
ALTER TABLE task_attempts
  ADD COLUMN IF NOT EXISTS lifecycle_state varchar(32) NOT NULL DEFAULT 'started';
ALTER TABLE task_attempts
  ADD COLUMN IF NOT EXISTS request_started_at timestamptz;
ALTER TABLE task_attempts
  ADD COLUMN IF NOT EXISTS response_received_at timestamptz;
ALTER TABLE task_attempts
  ADD COLUMN IF NOT EXISTS persistence_error text;

UPDATE task_attempts
SET lifecycle_state = CASE
  WHEN error_type IS NOT NULL THEN 'failed'
  WHEN response_status IS NOT NULL THEN 'response_received'
  ELSE 'started'
END
WHERE lifecycle_state = 'started';

ALTER TABLE task_attempts DROP CONSTRAINT IF EXISTS task_attempt_lifecycle_state_ck;
ALTER TABLE task_attempts ADD CONSTRAINT task_attempt_lifecycle_state_ck
  CHECK (lifecycle_state IN ('started','unknown','response_received','assets_persisting','assets_persisted','failed'));

ALTER TABLE generation_tasks DROP CONSTRAINT IF EXISTS generation_tasks_status_check;
ALTER TABLE generation_tasks ADD CONSTRAINT generation_tasks_status_check
  CHECK (status IN ('queued','running','reviewing','reconciliation_required','succeeded','partially_succeeded','failed','rejected','cancelled'));
