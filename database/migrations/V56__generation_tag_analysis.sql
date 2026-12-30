-- One analysis per generation, independent of image storage, model routing and billing.
-- A copy of the model identifier survives configuration removal. Never copy prompts or keys.
CREATE TABLE generation_tag_analyses (
  task_id uuid PRIMARY KEY REFERENCES generation_tasks(id) ON DELETE CASCADE,
  settings_version bigint NOT NULL CHECK (settings_version > 0),
  model_id uuid,
  model_version bigint,
  status varchar(16) NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending', 'running', 'succeeded', 'failed', 'skipped')),
  attempts smallint NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 6),
  claim_token uuid,
  due_at timestamptz NOT NULL DEFAULT now(),
  tags text[] NOT NULL DEFAULT '{}',
  failure_code varchar(32),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK ((status = 'running') = (claim_token IS NOT NULL)),
  CHECK (CASE WHEN status = 'succeeded' THEN
      cardinality(tags) BETWEEN 3 AND 5 AND array_ndims(tags) = 1 AND array_position(tags, NULL) IS NULL
    ELSE cardinality(tags) = 0 END)
);
CREATE INDEX generation_tag_analyses_due_idx ON generation_tag_analyses (due_at, task_id)
  WHERE status IN ('pending','running');

-- Removing privacy later must not cause a previously private prompt to be sent.
CREATE INDEX generation_privacy_audits_task_idx ON generation_privacy_audits (task_id);
