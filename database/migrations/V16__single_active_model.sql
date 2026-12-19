-- Only one model may be enabled for image generation at a time.
-- Keep the oldest active configuration when upgrading an existing database.
UPDATE models
SET status = 'disabled'
WHERE status = 'active'
  AND id NOT IN (
    SELECT id FROM models WHERE status = 'active' ORDER BY created_at, id LIMIT 1
  );

-- The admin API changes the active set inside one transaction.
CREATE UNIQUE INDEX model_one_active
  ON models ((status))
  WHERE status = 'active';
