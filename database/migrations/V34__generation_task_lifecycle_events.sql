-- Optional operational evidence. The trigger only records status transitions and never changes task state.
CREATE TABLE IF NOT EXISTS generation_task_lifecycle_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  task_id uuid NOT NULL,
  from_status varchar(32),
  to_status varchar(32) NOT NULL,
  occurred_at timestamptz NOT NULL DEFAULT now(),
  source varchar(64) NOT NULL DEFAULT 'database-trigger'
);
CREATE INDEX IF NOT EXISTS generation_task_lifecycle_events_time_idx
  ON generation_task_lifecycle_events (occurred_at DESC, task_id);
CREATE INDEX IF NOT EXISTS generation_task_lifecycle_events_task_idx
  ON generation_task_lifecycle_events (task_id, occurred_at DESC);

CREATE OR REPLACE FUNCTION record_generation_task_lifecycle_event()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'INSERT' OR NEW.status IS DISTINCT FROM OLD.status THEN
    INSERT INTO generation_task_lifecycle_events(task_id,from_status,to_status,occurred_at)
    VALUES (NEW.id, CASE WHEN TG_OP = 'INSERT' THEN NULL ELSE OLD.status END, NEW.status, now());
  END IF;
  RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS generation_task_lifecycle_event_trigger ON generation_tasks;
CREATE TRIGGER generation_task_lifecycle_event_trigger
  AFTER INSERT OR UPDATE OF status ON generation_tasks
  FOR EACH ROW EXECUTE FUNCTION record_generation_task_lifecycle_event();
