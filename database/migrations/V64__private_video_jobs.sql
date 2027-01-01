-- Private single-clip jobs. Do not let a V63 worker see a new generation.task.queued event.
DO $$ BEGIN
  IF EXISTS (SELECT FROM generation_tasks WHERE status IN ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V64 requires generation tasks to be drained';
  END IF;
END $$;

CREATE TABLE video_publications (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  draft_id uuid NOT NULL UNIQUE REFERENCES model_drafts(id),
  current_version integer NOT NULL CHECK (current_version>0),
  enabled boolean NOT NULL,
  sale_revision bigint NOT NULL DEFAULT 1 CHECK (sale_revision>0),
  UNIQUE(id,draft_id)
);
CREATE TABLE video_publication_versions (
  publication_id uuid NOT NULL,
  version integer NOT NULL CHECK(version>0),
  draft_id uuid NOT NULL,
  draft_version integer NOT NULL,
  protocol text NOT NULL CHECK(protocol IN ('vidu_video','bailian_video')),
  published_by varchar(128) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY(publication_id,version),
  UNIQUE(draft_id,draft_version),
  FOREIGN KEY(publication_id,draft_id) REFERENCES video_publications(id,draft_id),
  FOREIGN KEY(draft_id,draft_version) REFERENCES model_draft_versions(draft_id,version)
);
ALTER TABLE video_publications ADD CONSTRAINT video_current_version_fk
  FOREIGN KEY(id,current_version) REFERENCES video_publication_versions(publication_id,version)
  DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE video_publication_nodes (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  publication_id uuid NOT NULL, version integer NOT NULL,
  role text NOT NULL CHECK(role IN ('primary','backup')),
  base_url text NOT NULL,
  timeout_ms integer NOT NULL CHECK(timeout_ms BETWEEN 1000 AND 300000),
  encrypted_secret text NOT NULL CHECK(length(encrypted_secret)>0),
  revoked_at timestamptz,
  UNIQUE(publication_id,version,role),
  UNIQUE(id,publication_id,version),
  FOREIGN KEY(publication_id,version) REFERENCES video_publication_versions(publication_id,version)
);
CREATE TABLE video_catalog (
  singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
  default_id uuid REFERENCES video_publications(id),
  revision bigint NOT NULL DEFAULT 0
);
INSERT INTO video_catalog DEFAULT VALUES;
CREATE TABLE video_publication_audits (
  actor varchar(128) NOT NULL, request_id uuid NOT NULL,
  request_digest char(64) NOT NULL,
  publication_id uuid NOT NULL REFERENCES video_publications(id),
  operation text NOT NULL, role text, before_default uuid, after_state jsonb NOT NULL,
  previous_version integer NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY(actor,request_id)
);
CREATE INDEX video_publication_audit_time ON video_publication_audits(created_at DESC);
CREATE TABLE video_worker_capabilities (
  instance_id uuid PRIMARY KEY,
  ready boolean NOT NULL,
  detail varchar(96) NOT NULL,
  checked_at timestamptz NOT NULL DEFAULT now()
);

-- Older image uploads have no orientation metadata. Read their original when reused for a clip.
ALTER TABLE generation_reference_uploads ADD COLUMN display_swap boolean;

ALTER TABLE generation_tasks
  ADD COLUMN media_type text NOT NULL DEFAULT 'image',
  ALTER COLUMN image_count DROP NOT NULL,
  ALTER COLUMN image_cost_points DROP NOT NULL,
  ADD COLUMN video_publication_id uuid,
  ADD COLUMN video_publication_version integer,
  ADD COLUMN video_quote_id uuid,
  ADD COLUMN video_model_name varchar(128),
  ADD COLUMN video_parameters jsonb,
  ADD COLUMN clip_count smallint,
  ADD COLUMN duration_seconds smallint,
  ADD CONSTRAINT video_task_version_fk FOREIGN KEY(video_publication_id,video_publication_version)
    REFERENCES video_publication_versions(publication_id,version) MATCH FULL,
  ADD CONSTRAINT video_task_binding UNIQUE(id,video_publication_id,video_publication_version),
  ADD CONSTRAINT generation_task_media_uq UNIQUE(id,media_type),
  ADD CONSTRAINT generation_media_scope_ck CHECK (
    (media_type='image' AND image_count IS NOT NULL AND image_cost_points IS NOT NULL AND
      video_publication_id IS NULL AND video_quote_id IS NULL AND video_model_name IS NULL AND
      video_parameters IS NULL AND clip_count IS NULL AND duration_seconds IS NULL)
    OR (media_type='video' AND image_count IS NULL AND image_cost_points IS NULL AND image_parameters IS NULL
      AND image_publication_id IS NULL AND image_publication_version IS NULL AND NOT per_image
      AND is_private AND video_publication_id IS NOT NULL AND video_quote_id IS NOT NULL AND video_model_name IS NOT NULL
      AND clip_count IS NOT DISTINCT FROM 1 AND duration_seconds IS NOT NULL AND duration_seconds IN (5,10)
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
CREATE UNIQUE INDEX video_quote_uq ON generation_tasks(video_quote_id) WHERE video_quote_id IS NOT NULL;
CREATE INDEX video_inflight_idx ON generation_tasks(video_publication_id,status) WHERE media_type='video';

-- One durable queue entry per task. A fenced lease owns one submit, poll or local storage action.
CREATE TABLE video_jobs (
  task_id uuid PRIMARY KEY,
  publication_id uuid NOT NULL, version integer NOT NULL,
  node_id uuid NOT NULL,
  stage text NOT NULL DEFAULT 'queued',
  attempt smallint NOT NULL DEFAULT 0 CHECK(attempt BETWEEN 0 AND 2),
  lease uuid, lease_until timestamptz, next_run_at timestamptz DEFAULT now(),
  channel_digest char(64), upstream_id varchar(160), submitted_at timestamptz, accepted_at timestamptz,
  last_polled_at timestamptz, check_until timestamptz,
  poll_count integer NOT NULL DEFAULT 0 CHECK(poll_count>=0),
  storage_attempts integer NOT NULL DEFAULT 0 CHECK(storage_attempts>=0),
  result_secret text, result_expires_at timestamptz,
  receipt jsonb, issue varchar(120), updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT video_job_task_fk FOREIGN KEY(task_id,publication_id,version)
     REFERENCES generation_tasks(id,video_publication_id,video_publication_version),
  CONSTRAINT video_job_node_fk FOREIGN KEY(node_id,publication_id,version)
     REFERENCES video_publication_nodes(id,publication_id,version),
  CONSTRAINT video_job_channel_uq UNIQUE(channel_digest,upstream_id),
  CONSTRAINT video_job_lease_ck CHECK ((lease IS NULL)=(lease_until IS NULL)),
  CONSTRAINT video_job_state_ck CHECK (
    stage IN ('queued','submitting','polling','saving','reviewing','manual','failed','approved','rejected')
    AND (stage IN ('queued','submitting','polling','saving'))=(next_run_at IS NOT NULL)
    AND (stage<>'submitting' OR lease IS NOT NULL)
    AND (upstream_id IS NULL OR (channel_digest IS NOT NULL AND accepted_at IS NOT NULL))
    AND (stage NOT IN ('polling','saving','reviewing','approved','rejected') OR upstream_id IS NOT NULL)
    AND (stage<>'saving' OR (result_secret IS NOT NULL AND result_expires_at IS NOT NULL))
    AND (stage NOT IN ('reviewing','approved','rejected') OR receipt IS NOT NULL))
);
CREATE INDEX video_jobs_due ON video_jobs(next_run_at,task_id) WHERE next_run_at IS NOT NULL;
CREATE INDEX video_jobs_node_open ON video_jobs(node_id) WHERE next_run_at IS NOT NULL;

CREATE TABLE video_job_events (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  task_id uuid NOT NULL REFERENCES video_jobs(task_id),
  node_id uuid NOT NULL REFERENCES video_publication_nodes(id),
  stage text NOT NULL, action varchar(64) NOT NULL,
  actor varchar(128) NOT NULL, reason varchar(300), evidence varchar(300),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX video_job_events_task ON video_job_events(task_id,id);

ALTER TABLE generation_assets
  DROP CONSTRAINT generation_asset_media_type_ck,
  ADD COLUMN media_type text NOT NULL DEFAULT 'image',
  ADD COLUMN cover_key text,
  ADD COLUMN cover_size bigint,
  ADD COLUMN duration_ms integer,
  ADD COLUMN video_codec text,
  ADD COLUMN audio_codec text,
  ADD CONSTRAINT generation_asset_scope_fk FOREIGN KEY(task_id,media_type) REFERENCES generation_tasks(id,media_type),
  ADD CONSTRAINT generation_asset_media_type_ck CHECK (
    (media_type='image' AND (content_type IS NULL OR content_type IN ('image/png','image/jpeg','image/webp'))
      AND cover_key IS NULL AND cover_size IS NULL AND duration_ms IS NULL AND video_codec IS NULL AND audio_codec IS NULL)
    OR (media_type='video' AND content_type IS NOT DISTINCT FROM 'video/mp4' AND asset_index=0
      AND (byte_size BETWEEN 1 AND 100000000 AND duration_ms BETWEEN 4500 AND 10500
        AND video_codec='h264' AND cover_size BETWEEN 1 AND 5000000 AND
        (pixel_width,pixel_height) IN ((1280,720),(720,1280),(1920,1080),(1080,1920))) IS TRUE
      AND (audio_codec IS NULL OR audio_codec='aac') AND cover_key IS NOT NULL AND cover_key<>object_key));
CREATE UNIQUE INDEX video_cover_key_uq ON generation_assets(cover_key) WHERE cover_key IS NOT NULL;

-- A completed submission may only deliver its own duration, orientation and resolution.
CREATE FUNCTION guard_video_asset() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.media_type='video' AND NOT EXISTS (
    SELECT FROM generation_tasks t JOIN video_jobs j ON j.task_id=t.id
    WHERE t.id=NEW.task_id AND abs(t.duration_seconds*1000-NEW.duration_ms)<=500
      AND (t.aspect_ratio='16:9')=(NEW.pixel_width>NEW.pixel_height)
      AND (t.resolution='720p')=(least(NEW.pixel_width,NEW.pixel_height)=720)
      AND j.receipt->>'videoKey'=NEW.object_key AND j.receipt->>'coverKey'=NEW.cover_key
  ) THEN RAISE EXCEPTION 'Clip does not match order' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER video_asset_guard BEFORE INSERT OR UPDATE OF media_type,task_id,object_key,cover_key,duration_ms,pixel_width,pixel_height
ON generation_assets FOR EACH ROW EXECUTE FUNCTION guard_video_asset();
