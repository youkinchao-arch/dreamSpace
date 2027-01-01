-- Historical offers remain addressable from task/price snapshots. No catalog is replaced on upgrade.
DO $$ BEGIN
  IF EXISTS (SELECT FROM generation_tasks WHERE status IN ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V66 requires generation tasks to be drained';
  END IF;
END $$;

-- Keep the V63 built-in allowlist and the V65 immutable binding trigger. Only custom IDs expand.
ALTER TABLE image_publication_versions DROP CONSTRAINT image_publication_profile_ck,
  ADD CONSTRAINT image_publication_profile_ck CHECK (
    (custom_template IS NULL AND (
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
      ))
    )) OR (custom_template IS NOT NULL AND draft_id IS NOT NULL AND adapter<>'gpt_image_2'
      AND provider_model_id COLLATE "C" ~ '^[a-zA-Z0-9㐀-䶿一-鿿][a-zA-Z0-9㐀-䶿一-鿿 ._:/-]{0,127}$'
      AND provider_model_id !~ '([ /]$|[.][.]|//|/[.](/|$)|:/)'
      AND (adapter NOT LIKE 'gemini_%' OR provider_model_id !~ '[/:]'))
  );

-- This is distinct from disabling a model (reversible) or removing a preset (new drafts only).
CREATE TABLE model_archives (
  model_id uuid PRIMARY KEY REFERENCES models(id),
  actor varchar(128) NOT NULL CHECK (btrim(actor)<>''),
  reason varchar(240) NOT NULL CHECK (btrim(reason)<>''),
  archived_at timestamptz NOT NULL DEFAULT now()
);

CREATE FUNCTION guard_model_archive() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_TABLE_NAME='model_archives' THEN
    PERFORM 1 FROM models WHERE id=NEW.model_id AND status='disabled' FOR UPDATE;
    IF NOT FOUND OR EXISTS (SELECT FROM image_publications WHERE model_id=NEW.model_id AND enabled)
      OR EXISTS (SELECT FROM model_endpoints WHERE model_id=NEW.model_id AND enabled) THEN
      RAISE EXCEPTION 'Disable a model and its endpoints before archival' USING ERRCODE='23514';
    END IF;
  ELSIF EXISTS (SELECT FROM model_archives WHERE model_id=NEW.id) THEN
    RAISE EXCEPTION 'Archived models are read-only' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER model_archive_guard BEFORE INSERT OR UPDATE ON model_archives
  FOR EACH ROW EXECUTE FUNCTION guard_model_archive();
CREATE TRIGGER model_archived_write_guard BEFORE UPDATE ON models
  FOR EACH ROW EXECUTE FUNCTION guard_model_archive();
