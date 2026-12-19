-- Persist which fallback endpoint a task must resume on when its capacity is full.
-- The task can return to the durable queue without repeating a failed primary call.
ALTER TABLE generation_tasks
  ADD COLUMN IF NOT EXISTS pending_failover_endpoint_id uuid;

CREATE INDEX IF NOT EXISTS generation_tasks_pending_failover_idx
  ON generation_tasks(status, pending_failover_endpoint_id)
  WHERE pending_failover_endpoint_id IS NOT NULL;
