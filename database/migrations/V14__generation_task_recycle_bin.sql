ALTER TABLE generation_tasks ADD COLUMN IF NOT EXISTS deleted_at timestamptz;
CREATE INDEX IF NOT EXISTS generation_tasks_deleted_idx ON generation_tasks(user_id, deleted_at);
