-- Preserve the public generation parameters when a reviewed asset is published as inspiration.
ALTER TABLE inspiration_items
  ADD COLUMN IF NOT EXISTS aspect_ratio varchar(16),
  ADD COLUMN IF NOT EXISTS resolution varchar(16),
  ADD COLUMN IF NOT EXISTS image_count integer;

ALTER TABLE inspiration_items
  DROP CONSTRAINT IF EXISTS inspiration_image_count_ck,
  ADD CONSTRAINT inspiration_image_count_ck
    CHECK (image_count IS NULL OR image_count BETWEEN 1 AND 8);

UPDATE inspiration_items i
SET public_prompt = CASE WHEN trim(i.public_prompt) = '' THEN t.prompt ELSE i.public_prompt END,
    aspect_ratio = t.aspect_ratio,
    resolution = t.resolution,
    image_count = t.image_count
FROM generation_assets a
JOIN generation_tasks t ON t.id = a.task_id
WHERE i.asset_id = a.id
  AND (trim(i.public_prompt) = '' OR i.aspect_ratio IS NULL OR i.resolution IS NULL OR i.image_count IS NULL);
