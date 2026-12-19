ALTER TABLE generation_tasks ADD COLUMN is_private boolean NOT NULL DEFAULT false;
-- Only explicit deletions after this migration opt in; historical files are not swept.
ALTER TABLE generation_tasks ADD COLUMN storage_cleanup_requested_at timestamptz;
ALTER TABLE generation_assets ADD COLUMN cleanup_requested_at timestamptz;
ALTER TABLE generation_assets ADD COLUMN storage_deleted_at timestamptz;
ALTER TABLE generation_assets ADD COLUMN cleanup_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE generation_assets ADD COLUMN cleanup_next_attempt_at timestamptz;
ALTER TABLE generation_assets ADD COLUMN cleanup_last_error varchar(256);
CREATE INDEX generation_assets_cleanup_idx ON generation_assets(cleanup_next_attempt_at)
  WHERE storage_deleted_at IS NULL;
CREATE TABLE generation_privacy_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  task_id uuid NOT NULL REFERENCES generation_tasks(id),
  user_id uuid NOT NULL REFERENCES users(id),
  is_private boolean NOT NULL,
  removed_inspirations integer NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now()
);
