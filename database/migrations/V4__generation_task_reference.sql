ALTER TABLE generation_tasks
  ADD COLUMN reference_object_key text;

CREATE INDEX generation_tasks_user_created_idx
  ON generation_tasks(user_id, created_at DESC, id DESC);
