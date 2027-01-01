-- Private, ordered work for providers accepting one image per submission.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM generation_tasks WHERE status IN
      ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V63 requires all image tasks to be drained';
  END IF;
END $$;

ALTER TABLE model_providers DROP CONSTRAINT model_providers_protocol_check,
    ADD CONSTRAINT model_providers_protocol_check
      CHECK (protocol IN ('openai_images','bailian_images','gemini_images','xai_images','custom'));
ALTER TABLE model_endpoints DROP CONSTRAINT model_endpoints_protocol_check,
    ADD CONSTRAINT model_endpoints_protocol_check
      CHECK (protocol IN ('openai_images','bailian_images','gemini_images','xai_images','custom'));
ALTER TABLE image_publication_nodes DROP CONSTRAINT image_publication_nodes_protocol_check,
    ADD CONSTRAINT image_publication_nodes_protocol_check
      CHECK (protocol IN ('openai_images','bailian_images','gemini_images'));
ALTER TABLE image_publication_versions
    DROP CONSTRAINT image_publication_profile_ck,
    ADD CONSTRAINT image_publication_profile_ck CHECK (
      (adapter='gpt_image_2' AND provider_model_id='gpt-image-2' AND draft_id IS NULL)
      OR (draft_id IS NOT NULL AND (
        (adapter='qwen_image_3' AND provider_model_id IN ('qwen-image-3.0-pro','qwen-image-3.0'))
        OR (adapter IN ('gpt_image_26','gpt_image_26_quality')
            AND provider_model_id IN ('gpt-image-2.6-flare','gpt-image-2.6-sunburst'))
        OR (adapter IN ('gpt_image_25','gpt_image_25_quality')
            AND provider_model_id IN ('gpt-image-2.5-flare','gpt-image-2.5-sunburst'))
        OR (adapter IN ('gpt_image_2_standard','gpt_image_2_quality') AND provider_model_id='gpt-image-2')
        OR (adapter='gemini_banana' AND provider_model_id IN
            ('gemini-nano-banana-3','gemini-nano-banana-2.1','gemini-3.1-flash-image'))
        OR (adapter='gemini_banana_lite' AND provider_model_id='gemini-3.1-flash-lite-image')
        OR (adapter='gemini_banana_pro' AND provider_model_id='gemini-3-pro-image')
      )));

ALTER TABLE generation_tasks
    ADD COLUMN per_image boolean NOT NULL DEFAULT false,
    DROP CONSTRAINT generation_reference_count_ck,
    ADD CONSTRAINT generation_reference_count_ck CHECK (reference_count IS NULL OR
        (reference_count BETWEEN 0 AND CASE WHEN per_image THEN 14 ELSE 10 END
         AND (reference_count=1)=(reference_object_key IS NOT NULL))),
    ADD CONSTRAINT generation_unit_scope_ck CHECK (NOT per_image OR
        (image_publication_id IS NOT NULL AND reference_count IS NOT NULL AND image_count BETWEEN 1 AND 4));

-- Reject a forged per-image flag or over-limit references even for direct writers.
CREATE FUNCTION enforce_generation_image_profile() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE kind text;
BEGIN
  SELECT adapter INTO kind FROM image_publication_versions
    WHERE publication_id=NEW.image_publication_id AND version=NEW.image_publication_version;
  IF NEW.per_image IS DISTINCT FROM coalesce(kind IN ('gemini_banana','gemini_banana_lite','gemini_banana_pro'),false)
    OR NEW.reference_count > (CASE
        WHEN NEW.per_image THEN 14
        WHEN kind='qwen_image_3' THEN 3
        WHEN kind IN ('gpt_image_26','gpt_image_26_quality','gpt_image_25','gpt_image_25_quality') THEN 10
        ELSE 1 END) THEN
    RAISE EXCEPTION 'Invalid execution profile or reference count' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER generation_image_profile_guard
    BEFORE INSERT OR UPDATE OF image_publication_id,image_publication_version,per_image,reference_count
    ON generation_tasks FOR EACH ROW EXECUTE FUNCTION enforce_generation_image_profile();

-- The locked parent owns the user, version, reference order, reservation and claim lease.
CREATE TABLE generation_image_units (
    task_id uuid NOT NULL REFERENCES generation_tasks(id),
    unit_index smallint NOT NULL CHECK(unit_index BETWEEN 0 AND 3),
    state varchar(16) NOT NULL DEFAULT 'queued'
      CHECK(state IN ('queued','sending','received','stored','failed','unknown','cancelled')),
    lease uuid,
    attempt_no integer,
    object_key text,
    object_digest char(64),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(task_id,unit_index),
    CONSTRAINT generation_unit_lease_ck CHECK ((state IN ('sending','received'))=(lease IS NOT NULL)),
    CONSTRAINT generation_unit_receipt_ck CHECK (
      (object_key IS NULL)=(object_digest IS NULL) AND
      (state NOT IN ('stored','received') OR object_digest IS NOT NULL) AND
      (state NOT IN ('sending','received','stored','unknown') OR attempt_no IS NOT NULL)),
    FOREIGN KEY(task_id,attempt_no) REFERENCES task_attempts(task_id,attempt_no)
);
CREATE UNIQUE INDEX generation_one_unit_in_flight ON generation_image_units(task_id)
    WHERE state IN ('sending','received','unknown');
ALTER TABLE task_attempts ADD COLUMN unit_index smallint,
    ADD CONSTRAINT generation_attempt_unit_fk FOREIGN KEY(task_id,unit_index)
      REFERENCES generation_image_units(task_id,unit_index);

-- No time-based release for an unconfirmed per-image submission.
ALTER TABLE generation_reconciliations DROP CONSTRAINT generation_reconciliations_issue_check,
    ADD CONSTRAINT generation_reconciliations_issue_check CHECK (issue IN ('storage','ledger','assets','unit'));
