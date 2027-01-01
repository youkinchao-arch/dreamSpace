-- Drain consumers first. V60 tasks retain their single key and original fingerprint.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM generation_tasks WHERE status IN
      ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V61 requires all image tasks to be drained';
  END IF;
END $$;

ALTER TABLE image_publication_versions
    DROP CONSTRAINT image_publication_versions_adapter_check,
    DROP CONSTRAINT image_publication_versions_check,
    ADD CONSTRAINT image_publication_family_ck CHECK (
      (adapter='gpt_image_2' AND provider_model_id='gpt-image-2' AND draft_id IS NULL)
      OR (adapter='qwen_image_3' AND provider_model_id IN ('qwen-image-3.0-pro','qwen-image-3.0') AND draft_id IS NOT NULL)
      OR (adapter='gpt_image_26' AND provider_model_id IN ('gpt-image-2.6-flare','gpt-image-2.6-sunburst') AND draft_id IS NOT NULL));

ALTER TABLE model_endpoints DROP CONSTRAINT model_endpoints_timeout_ms_check,
    ADD CONSTRAINT image_endpoint_timeout_ck CHECK (
      timeout_ms BETWEEN 1000 AND CASE WHEN protocol='bailian_images' THEN 600000 ELSE 300000 END);
ALTER TABLE image_publication_nodes DROP CONSTRAINT image_publication_nodes_timeout_ms_check,
    ADD CONSTRAINT image_node_timeout_ck CHECK (
      timeout_ms BETWEEN 1000 AND CASE WHEN protocol='bailian_images' THEN 600000 ELSE 300000 END);

ALTER TABLE generation_tasks
    ADD COLUMN reference_count smallint,
    ADD CONSTRAINT generation_reference_count_ck CHECK (reference_count IS NULL OR
        (reference_count BETWEEN 0 AND 10 AND (reference_count=1)=(reference_object_key IS NOT NULL))),
    ADD CONSTRAINT generation_reference_owner_uq UNIQUE (id,user_id,reference_count);
ALTER TABLE generation_reference_uploads
    ADD CONSTRAINT generation_upload_owner_uq UNIQUE (id,user_id);

CREATE TABLE generation_task_references (
    task_id uuid NOT NULL,
    user_id uuid NOT NULL,
    position smallint NOT NULL,
    reference_count smallint NOT NULL,
    upload_id uuid NOT NULL,
    PRIMARY KEY(task_id,position),
    UNIQUE(task_id,upload_id),
    CONSTRAINT generation_reference_position_ck CHECK(position BETWEEN 1 AND reference_count),
    FOREIGN KEY(task_id,user_id,reference_count) REFERENCES generation_tasks(id,user_id,reference_count),
    FOREIGN KEY(upload_id,user_id) REFERENCES generation_reference_uploads(id,user_id)
);
CREATE INDEX generation_task_references_upload_idx ON generation_task_references(upload_id,task_id);

-- An existing legacy task, a recoverable task or an unfinished task always protects the upload.
CREATE VIEW generation_reference_bindings AS
SELECT b.upload_id,t.id task_id,
       (t.deleted_at IS NOT NULL AND t.storage_cleanup_requested_at IS NOT NULL
        AND t.status IN ('succeeded','partially_succeeded','failed','rejected','cancelled')) releasable
FROM generation_task_references b JOIN generation_tasks t ON t.id=b.task_id
UNION ALL
SELECT u.id,t.id,
       (t.deleted_at IS NOT NULL AND t.storage_cleanup_requested_at IS NOT NULL
        AND t.status IN ('succeeded','partially_succeeded','failed','rejected','cancelled'))
FROM generation_tasks t JOIN generation_reference_uploads u
  ON u.reference_key=t.reference_object_key AND u.user_id=t.user_id
WHERE t.reference_count IS NULL;
