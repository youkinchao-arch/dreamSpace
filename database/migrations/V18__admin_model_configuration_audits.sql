CREATE TABLE IF NOT EXISTS model_configuration_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  model_code varchar(64) NOT NULL,
  changed_by varchar(64),
  before_state jsonb,
  after_state jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS model_configuration_audits_created_idx
  ON model_configuration_audits(created_at DESC);

ALTER TABLE task_attempts ADD COLUMN IF NOT EXISTS failover_reason text;
