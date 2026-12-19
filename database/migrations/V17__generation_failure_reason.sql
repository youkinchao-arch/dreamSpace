-- Keep the terminal failure explainable without exposing provider credentials.
ALTER TABLE generation_tasks ADD COLUMN IF NOT EXISTS failure_reason text;
ALTER TABLE task_attempts ADD COLUMN IF NOT EXISTS error_message text;
UPDATE generation_tasks t
SET failure_reason = x.reason
FROM (
  SELECT task_id,
    string_agg(concat(node_role, '节点 ', coalesce('HTTP ' || response_status, error_type),
      case when error_message is null or error_message = '' then '' else ': ' || error_message end), '； ' order by attempt_no) reason
  FROM task_attempts
  WHERE error_type IS NOT NULL
  GROUP BY task_id
) x
WHERE t.id = x.task_id AND t.status = 'failed' AND t.failure_reason IS NULL;
