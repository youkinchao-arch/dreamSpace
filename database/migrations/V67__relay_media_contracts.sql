-- Compatibility templates are available to the editor, never automatically put on sale.
DO $$ BEGIN
  IF EXISTS (SELECT FROM generation_tasks WHERE status IN ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V67 requires generation tasks to be drained';
  END IF;
END $$;

ALTER TABLE model_presets DROP CONSTRAINT model_preset_binding_ck,
  ADD CONSTRAINT model_preset_binding_ck CHECK (
    CASE WHEN binding IS NULL THEN version=1 AND code ~ '^(I(0[1-9]|[12][0-9]|3[0-2])|V(0[1-9]|1[0-2]))$'
    ELSE jsonb_typeof(binding)='object' AND binding ?& ARRAY['template','provider','models','choices']
      AND jsonb_typeof(binding->'models')='object' AND jsonb_array_length(binding->'choices')>0
      AND length(binding->>'provider') BETWEEN 1 AND 128
      AND ((media='image' AND binding->>'template' ~ '^I(0[1-9]|[12][0-9]|3[0-4])$')
        OR (media='video' AND binding->>'template' ~ '^V(0[1-9]|1[0-4])$')) END IS TRUE);

-- A version upgrade of an unpublished draft must not reinterpret its earlier snapshots.
CREATE TABLE model_draft_preset_history (
  draft_id uuid NOT NULL, version integer NOT NULL, preset_code varchar(16) NOT NULL, preset_version integer NOT NULL,
  PRIMARY KEY(draft_id,version),
  FOREIGN KEY(draft_id,version) REFERENCES model_draft_versions(draft_id,version),
  FOREIGN KEY(preset_code,preset_version) REFERENCES model_presets(code,version)
);
CREATE FUNCTION pin_previous_draft_preset() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.preset_code<>OLD.preset_code OR NEW.preset_version<=OLD.preset_version
     OR EXISTS (SELECT FROM image_publications WHERE draft_id=OLD.id)
     OR EXISTS (SELECT FROM video_publications WHERE draft_id=OLD.id) THEN
    RAISE EXCEPTION 'Cannot rebind this draft' USING ERRCODE='23514';
  END IF;
  INSERT INTO model_draft_preset_history(draft_id,version,preset_code,preset_version)
    SELECT draft_id,version,OLD.preset_code,OLD.preset_version FROM model_draft_versions
    WHERE draft_id=OLD.id ON CONFLICT DO NOTHING;
  RETURN NEW;
END $$;
CREATE TRIGGER draft_preset_history_guard BEFORE UPDATE OF preset_code,preset_version ON model_drafts
  FOR EACH ROW WHEN ((NEW.preset_code,NEW.preset_version) IS DISTINCT FROM (OLD.preset_code,OLD.preset_version))
  EXECUTE FUNCTION pin_previous_draft_preset();

CREATE OR REPLACE FUNCTION enforce_generation_image_profile() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE kind text;
BEGIN
  SELECT adapter INTO kind FROM image_publication_versions
    WHERE publication_id=NEW.image_publication_id AND version=NEW.image_publication_version;
  IF NEW.per_image IS DISTINCT FROM coalesce(kind IN ('gemini_banana','gemini_banana_lite','gemini_banana_pro','relay_image','relay_image_2k'),false)
    OR NEW.reference_count > (CASE
        WHEN kind IN ('gemini_banana','gemini_banana_lite','gemini_banana_pro') THEN 14
        WHEN kind='qwen_image_3' THEN 3
        WHEN kind IN ('gpt_image_26','gpt_image_26_quality','gpt_image_25','gpt_image_25_quality') THEN 10
        ELSE 1 END) THEN
    RAISE EXCEPTION 'Invalid execution profile or reference count' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;

ALTER TABLE video_publication_versions DROP CONSTRAINT video_publication_versions_protocol_check,
  ADD CONSTRAINT video_publication_versions_protocol_check CHECK
    (protocol IN ('vidu_video','bailian_video','nyro_h3_video','nyro_muse_video'));

ALTER TABLE generation_tasks DROP CONSTRAINT generation_media_scope_ck,
  ADD CONSTRAINT generation_media_scope_ck CHECK (
    (media_type='image' AND image_count IS NOT NULL AND image_cost_points IS NOT NULL AND
      video_publication_id IS NULL AND video_quote_id IS NULL AND video_model_name IS NULL AND
      video_parameters IS NULL AND clip_count IS NULL AND duration_seconds IS NULL)
    OR (media_type='video' AND image_count IS NULL AND image_cost_points IS NULL AND image_parameters IS NULL
      AND image_publication_id IS NULL AND image_publication_version IS NULL AND NOT per_image
      AND is_private AND video_publication_id IS NOT NULL AND video_quote_id IS NOT NULL AND video_model_name IS NOT NULL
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

ALTER TABLE generation_assets DROP CONSTRAINT generation_asset_media_type_ck,
  ADD CONSTRAINT generation_asset_media_type_ck CHECK (
    (media_type='image' AND (content_type IS NULL OR content_type IN ('image/png','image/jpeg','image/webp'))
      AND cover_key IS NULL AND cover_size IS NULL AND duration_ms IS NULL AND video_codec IS NULL AND audio_codec IS NULL)
    OR (media_type='video' AND content_type IS NOT DISTINCT FROM 'video/mp4' AND asset_index=0
      AND (byte_size BETWEEN 1 AND 100000000 AND duration_ms BETWEEN 3500 AND 30500
        AND video_codec='h264' AND cover_size BETWEEN 1 AND 5000000 AND
        (pixel_width,pixel_height) IN ((1280,720),(720,1280),(1920,1080),(1080,1920))) IS TRUE
      AND (audio_codec IS NULL OR audio_codec='aac') AND cover_key IS NOT NULL AND cover_key<>object_key));

-- Keep V11/V12 at 5/10 seconds. Enforce both the protocol and the narrower published selection.
CREATE FUNCTION guard_video_task_contract() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE kind text; cfg jsonb;
BEGIN
  IF NEW.media_type<>'video' THEN RETURN NEW; END IF;
  SELECT v.protocol,d.configuration INTO STRICT kind,cfg FROM video_publication_versions v
    JOIN model_draft_versions d ON (d.draft_id,d.version)=(v.draft_id,v.draft_version)
    WHERE (v.publication_id,v.version)=(NEW.video_publication_id,NEW.video_publication_version);
  IF kind IN ('vidu_video','bailian_video') THEN
    IF NEW.duration_seconds IN (5,10) THEN RETURN NEW; END IF;
  ELSIF NEW.resolution='720p' AND NEW.video_parameters->>'mode'='text'
    AND (kind='nyro_h3_video' AND NEW.duration_seconds IN (20,30)
      OR kind='nyro_muse_video' AND NEW.duration_seconds BETWEEN 4 AND 30)
    AND cfg->>'protocol'=kind AND cfg->'fields'->'resolution' ? NEW.resolution
    AND EXISTS (SELECT FROM jsonb_array_elements(cfg->'modes') m WHERE m->>'id'='text'
      AND m->'fields'->'ratio' ? NEW.aspect_ratio AND m->'fields'->'duration' ? NEW.duration_seconds::text)
    THEN RETURN NEW;
  END IF;
  RAISE EXCEPTION 'Video specification not published' USING ERRCODE='23514';
END $$;
CREATE TRIGGER video_task_contract_guard BEFORE INSERT OR UPDATE OF media_type,video_publication_id,
    video_publication_version,duration_seconds,resolution,aspect_ratio,video_parameters ON generation_tasks
  FOR EACH ROW EXECUTE FUNCTION guard_video_task_contract();
