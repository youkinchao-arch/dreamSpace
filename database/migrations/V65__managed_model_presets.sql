-- Built-in V1 rows stay intact. Each new immutable version binds one V1 contract.
DO $$ BEGIN
  IF EXISTS (SELECT FROM generation_tasks WHERE status IN ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V65 requires generation tasks to be drained';
  END IF;
END $$;

ALTER TABLE model_presets ADD COLUMN binding jsonb,
  ADD CONSTRAINT model_preset_binding_ck CHECK (
    CASE WHEN binding IS NULL THEN version=1 AND code ~ '^(I(0[1-9]|[12][0-9]|3[0-2])|V(0[1-9]|1[0-2]))$'
    ELSE jsonb_typeof(binding)='object' AND binding ?& ARRAY['template','provider','models','choices']
      AND jsonb_typeof(binding->'models')='object' AND jsonb_array_length(binding->'choices')>0
      AND length(binding->>'provider') BETWEEN 1 AND 128
      AND ((media='image' AND binding->>'template' ~ '^I(0[1-9]|[12][0-9]|3[0-2])$')
        OR (media='video' AND binding->>'template' ~ '^V(0[1-9]|1[0-2])$')) END IS TRUE);

CREATE TABLE model_preset_heads (
  code varchar(16) PRIMARY KEY,
  current_version integer NOT NULL,
  revision integer NOT NULL DEFAULT 1 CHECK (revision>=current_version),
  archived boolean NOT NULL DEFAULT false,
  FOREIGN KEY(code,current_version) REFERENCES model_presets(code,version)
);
INSERT INTO model_preset_heads(code,current_version) SELECT code,version FROM model_presets;

CREATE TABLE model_preset_audits (
  actor varchar(128) NOT NULL, request_id uuid NOT NULL, request_digest char(64) NOT NULL,
  operation text NOT NULL CHECK (operation IN ('create','version','archive','restore')),
  code varchar(16) NOT NULL, version integer NOT NULL, revision integer NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY(actor,request_id), UNIQUE(code,revision),
  FOREIGN KEY(code,version) REFERENCES model_presets(code,version)
);

-- Preserve the exact V63 allowlist for legacy and built-in releases. Custom calls
-- require an exact draft -> immutable preset -> template, adapter and model match.
ALTER TABLE image_publication_versions ADD COLUMN custom_template varchar(16);
DO $$
DECLARE original text;
BEGIN
  SELECT pg_get_expr(conbin,conrelid) INTO STRICT original FROM pg_constraint
   WHERE conrelid='image_publication_versions'::regclass AND conname='image_publication_profile_ck';
  ALTER TABLE image_publication_versions DROP CONSTRAINT image_publication_profile_ck;
  EXECUTE format('ALTER TABLE image_publication_versions ADD CONSTRAINT image_publication_profile_ck CHECK (
    (custom_template IS NULL AND (%s)) OR (custom_template IS NOT NULL AND draft_id IS NOT NULL
      AND adapter<>''gpt_image_2'' AND provider_model_id ~ ''^[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,127}$''))',original);
END $$;

CREATE FUNCTION guard_image_preset_binding() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE b jsonb;
BEGIN
  IF NEW.draft_id IS NOT NULL THEN
    SELECT p.binding INTO STRICT b FROM model_drafts d JOIN model_presets p
      ON (p.code,p.version)=(d.preset_code,d.preset_version)
      WHERE d.id=NEW.draft_id AND p.media='image';
  END IF;
  IF b IS NOT NULL AND ((b->>'adapter') IS DISTINCT FROM NEW.adapter
      OR (b->'models'->>'image') IS DISTINCT FROM NEW.provider_model_id) THEN
    RAISE EXCEPTION 'Published image preset binding mismatch' USING ERRCODE='23514';
  END IF;
  NEW.custom_template=b->>'template';
  RETURN NEW;
END $$;
CREATE TRIGGER image_preset_binding_guard BEFORE INSERT OR UPDATE ON image_publication_versions
  FOR EACH ROW EXECUTE FUNCTION guard_image_preset_binding();
