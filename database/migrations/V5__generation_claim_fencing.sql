ALTER TABLE generation_tasks
  ADD COLUMN IF NOT EXISTS claim_token uuid,
  ADD COLUMN IF NOT EXISTS claimed_at timestamptz;

CREATE INDEX IF NOT EXISTS generation_tasks_claim_idx
  ON generation_tasks(status, claimed_at);

ALTER TABLE generation_tasks
  ADD CONSTRAINT generation_task_claim_consistency_ck
  CHECK ((status = 'running' AND claim_token IS NOT NULL) OR status <> 'running');
