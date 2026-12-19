BEGIN;
ALTER TABLE generation_sessions ADD COLUMN IF NOT EXISTS title varchar(80) NOT NULL DEFAULT '创作会话';
ALTER TABLE generation_sessions ADD COLUMN IF NOT EXISTS deleted_at timestamptz;
CREATE INDEX IF NOT EXISTS generation_tasks_session_time_idx ON generation_tasks(session_id, created_at, id);
COMMIT;
