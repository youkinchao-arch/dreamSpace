-- Preserve the privacy selected on every existing task. Only new admissions and the owner's
-- ordinary privacy operation can change it. Keep the full video/billing contract in place.
ALTER TABLE generation_tasks DROP CONSTRAINT generation_media_scope_ck,
  ADD CONSTRAINT generation_media_scope_ck CHECK (
    (media_type='image' AND image_count IS NOT NULL AND image_cost_points IS NOT NULL AND
      video_publication_id IS NULL AND video_quote_id IS NULL AND video_model_name IS NULL AND
      video_parameters IS NULL AND clip_count IS NULL AND duration_seconds IS NULL)
    OR (media_type='video' AND image_count IS NULL AND image_cost_points IS NULL AND image_parameters IS NULL
      AND image_publication_id IS NULL AND image_publication_version IS NULL AND NOT per_image
      AND video_publication_id IS NOT NULL AND video_quote_id IS NOT NULL AND video_model_name IS NOT NULL
      AND clip_count IS NOT DISTINCT FROM 1 AND duration_seconds IS NOT NULL AND duration_seconds BETWEEN 4 AND 30
      AND resolution IN ('720p','1080p') AND aspect_ratio IN ('16:9','9:16') AND request_fingerprint IS NOT NULL
      AND reference_count IS NOT NULL AND video_parameters IS NOT NULL AND jsonb_typeof(video_parameters)='object'
      AND video_parameters ?& array['mode','unit','points','total','spec','promotion','durationSeconds']
      AND (video_parameters->>'mode' IN ('text','single','first')
        AND reference_count=CASE WHEN video_parameters->>'mode'='text' THEN 0 ELSE 1 END
        AND (video_parameters->>'role') IS NOT DISTINCT FROM (CASE video_parameters->>'mode' WHEN 'first' THEN 'first' WHEN 'single' THEN 'image' END)
        AND (video_parameters->>'durationSeconds')::integer=duration_seconds
        AND video_parameters->>'unit' IN ('second','clip') AND reserved_points>0
        AND (video_parameters->>'points')::bigint*CASE WHEN video_parameters->>'unit'='second' THEN duration_seconds ELSE 1 END=reserved_points
        AND (video_parameters->>'total')::bigint=reserved_points) IS TRUE));

ALTER TABLE video_publications ADD COLUMN archived_at timestamptz,
  ADD CONSTRAINT video_archive_disabled_ck CHECK(archived_at IS NULL OR NOT enabled);

INSERT INTO permissions(code,name) VALUES ('models.transfer','迁移完整模型配置及凭据') ON CONFLICT DO NOTHING;
INSERT INTO role_permissions(role_id,permission_id)
SELECT r.id,p.id FROM roles r JOIN permissions p ON p.code='models.transfer'
WHERE r.code='SUPER_ADMIN' ON CONFLICT DO NOTHING;

CREATE TABLE model_transfer_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  actor varchar(64) NOT NULL, operation text NOT NULL CHECK (operation IN ('export','import')),
  request_id uuid NOT NULL, file_digest text, summary jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE(actor,operation,request_id)
);

ALTER TABLE model_presets DROP CONSTRAINT model_preset_binding_ck,
  ADD CONSTRAINT model_preset_binding_ck CHECK (
    CASE WHEN binding IS NULL THEN version=1 AND code ~ '^(I(0[1-9]|[12][0-9]|3[0-2])|V(0[1-9]|1[0-2]))$'
    ELSE jsonb_typeof(binding)='object' AND binding ?& ARRAY['template','provider','models','choices']
      AND jsonb_typeof(binding->'models')='object' AND jsonb_array_length(binding->'choices')>0
      AND length(binding->>'provider') BETWEEN 1 AND 128
      AND ((media='image' AND binding->>'template' ~ '^I(0[1-9]|[12][0-9]|3[0-9])$')
        OR (media='video' AND binding->>'template' ~ '^V(0[1-9]|1[0-4])$')) END IS TRUE);

CREATE OR REPLACE FUNCTION enforce_generation_image_profile() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE kind text;
BEGIN
  SELECT adapter INTO kind FROM image_publication_versions
    WHERE publication_id=NEW.image_publication_id AND version=NEW.image_publication_version;
  IF NEW.per_image IS DISTINCT FROM coalesce(kind IN ('gemini_banana','gemini_banana_lite','gemini_banana_pro','relay_image','relay_image_2k',
        'relay_image_grok','relay_image_seedream','relay_image_seedream_2k','relay_image_qwen21','relay_image_z'),false)
    OR NEW.reference_count > (CASE
        WHEN kind IN ('gemini_banana','gemini_banana_lite','gemini_banana_pro') THEN 14
        WHEN kind='qwen_image_3' THEN 3
        WHEN kind IN ('gpt_image_26','gpt_image_26_quality','gpt_image_25','gpt_image_25_quality') THEN 10
        ELSE 1 END) THEN
    RAISE EXCEPTION 'Invalid execution profile or reference count' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;

-- Only the original one-draft imports are eligible. Never republish a later operator edit.
-- The admin service appends the upgraded versions and signs their price scopes atomically
-- using the same canonical serialization as a manual configuration change.
CREATE TABLE catalog_upgrade_v69 (
  draft_id uuid PRIMARY KEY REFERENCES model_drafts(id), source_version integer NOT NULL,
  template varchar(16) NOT NULL, completed_at timestamptz
);
INSERT INTO catalog_upgrade_v69(draft_id,source_version,template)
SELECT draft_id,version,target FROM (
  SELECT d.id draft_id,d.version,CASE
    WHEN v.adapter='gpt_image_25_quality' AND v.custom_template IN ('I06','I08') THEN v.custom_template
    WHEN v.adapter='relay_image_2k' AND v.provider_model_id IN ('无限制-Seedream-5-Pro-2K','无限制-Seedream-5.5-2K') THEN 'I37'
    WHEN v.adapter='relay_image' THEN CASE
      WHEN v.provider_model_id IN ('grok-imagine-image','grok-imagine-image-2.0','grok-imagine-image-quality') THEN 'I35'
      WHEN v.provider_model_id IN ('seedream-5.0-pro','seedream-5.5','无限制-Seedream-5-Pro','无限制-Seedream-5.5') THEN 'I36'
      WHEN v.provider_model_id='完全无限制-Qwen-2.1' THEN 'I38'
      WHEN v.provider_model_id='完全无限制-Z-Image' THEN 'I39' END
  END target
  FROM model_drafts d
  JOIN model_draft_versions x ON (x.draft_id,x.version)=(d.id,d.version)
  JOIN image_publications a ON a.draft_id=d.id
  JOIN image_publication_versions v ON (v.publication_id,v.version)=(a.id,a.current_version)
  JOIN model_preset_heads h ON (h.code,h.current_version)=(d.preset_code,d.preset_version)
  WHERE NOT h.archived AND a.enabled AND d.version=v.draft_version
    AND x.changed_by IN ('local-catalog-v66','local-catalog-v67') AND x.price_approved_by IS NOT NULL
    AND NOT EXISTS (SELECT FROM model_drafts other WHERE other.id<>d.id AND other.preset_code=d.preset_code)
) candidates WHERE target IS NOT NULL;

CREATE OR REPLACE FUNCTION pin_previous_draft_preset() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.preset_code<>OLD.preset_code OR NEW.preset_version<=OLD.preset_version
     OR (EXISTS (SELECT FROM image_publications WHERE draft_id=OLD.id) AND NOT EXISTS (
         SELECT FROM catalog_upgrade_v69 q JOIN model_presets p ON (p.code,p.version)=(NEW.preset_code,NEW.preset_version)
         WHERE q.draft_id=OLD.id AND q.source_version=OLD.version AND q.completed_at IS NULL
           AND NEW.preset_version=OLD.preset_version+1 AND p.binding->>'template'=q.template
           AND p.binding->'models'=(SELECT binding->'models' FROM model_presets
                                    WHERE (code,version)=(OLD.preset_code,OLD.preset_version))))
     OR EXISTS (SELECT FROM video_publications WHERE draft_id=OLD.id) THEN
    RAISE EXCEPTION 'Cannot rebind this draft' USING ERRCODE='23514';
  END IF;
  INSERT INTO model_draft_preset_history(draft_id,version,preset_code,preset_version)
    SELECT draft_id,version,OLD.preset_code,OLD.preset_version FROM model_draft_versions
    WHERE draft_id=OLD.id ON CONFLICT DO NOTHING;
  RETURN NEW;
END $$;

-- Short-lived preview receipts bind the same encrypted file and local configuration to one operator.
CREATE TABLE model_transfer_previews (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  actor varchar(128) NOT NULL,
  file_digest text NOT NULL,
  target_revision text NOT NULL,
  expires_at timestamptz NOT NULL DEFAULT now()+interval '15 minutes'
);
CREATE INDEX model_transfer_preview_expiry ON model_transfer_previews(expires_at);
