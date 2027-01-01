-- A display name or shared provider model must never select legacy billing.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM generation_tasks WHERE status IN
      ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V62 requires all image tasks to be drained';
  END IF;
END $$;

ALTER TABLE image_publication_versions
    DROP CONSTRAINT image_publication_family_ck,
    ADD CONSTRAINT image_publication_profile_ck CHECK (
      (adapter='gpt_image_2' AND provider_model_id='gpt-image-2' AND draft_id IS NULL)
      OR (draft_id IS NOT NULL AND (
        (adapter='qwen_image_3' AND provider_model_id IN ('qwen-image-3.0-pro','qwen-image-3.0'))
        OR (adapter IN ('gpt_image_26','gpt_image_26_quality')
            AND provider_model_id IN ('gpt-image-2.6-flare','gpt-image-2.6-sunburst'))
        OR (adapter IN ('gpt_image_25','gpt_image_25_quality')
            AND provider_model_id IN ('gpt-image-2.5-flare','gpt-image-2.5-sunburst'))
        OR (adapter IN ('gpt_image_2_standard','gpt_image_2_quality') AND provider_model_id='gpt-image-2')
      )));
