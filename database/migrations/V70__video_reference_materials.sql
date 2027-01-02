-- Optional video references are not the legacy first-frame/image bundle.
-- Only the owner may attach an upload. No material URL belongs in a public task snapshot.
ALTER TABLE video_worker_capabilities ADD COLUMN supports_materials boolean NOT NULL DEFAULT false;

CREATE TABLE video_material_uploads (
  id uuid PRIMARY KEY,
  user_id uuid NOT NULL REFERENCES users(id),
  kind text NOT NULL CHECK (kind IN ('image','video')),
  object_key text NOT NULL UNIQUE,
  content_type text NOT NULL,
  byte_size bigint NOT NULL,
  sha256 char(64) NOT NULL CHECK (sha256 ~ '^[a-f0-9]{64}$'),
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL DEFAULT now() + interval '24 hours',
  ready boolean NOT NULL DEFAULT false,
  CHECK (byte_size > 0 AND
     ((kind = 'image' AND content_type IN ('image/png','image/jpeg') AND byte_size <= 10000000)
      OR (kind = 'video' AND content_type = 'video/mp4' AND byte_size <= 100000000))),
  UNIQUE (id,user_id,kind)
);
CREATE INDEX video_material_by_owner ON video_material_uploads(user_id,expires_at);
CREATE INDEX video_material_expiry ON video_material_uploads(expires_at);

CREATE TABLE video_task_materials (
  task_id uuid NOT NULL REFERENCES video_jobs(task_id),
  user_id uuid NOT NULL,
  legacy_count smallint NOT NULL DEFAULT 0 CHECK (legacy_count=0),
  position smallint NOT NULL CHECK (position BETWEEN 1 AND 22),
  kind text NOT NULL CHECK (kind IN ('image','video')),
  upload_id uuid,
  encrypted_url text,
  delivery_origin text,
  grant_hash char(64) UNIQUE,
  grant_until timestamptz,
  PRIMARY KEY (task_id,position),
  FOREIGN KEY (task_id,user_id,legacy_count) REFERENCES generation_tasks(id,user_id,reference_count),
  FOREIGN KEY (upload_id,user_id,kind) REFERENCES video_material_uploads(id,user_id,kind),
  CHECK ((upload_id IS NULL) <> (encrypted_url IS NULL)),
  CHECK (encrypted_url IS NULL OR encrypted_url LIKE 'v1:%' OR encrypted_url LIKE 'v2:%'),
  CHECK ((delivery_origin IS NULL) = (upload_id IS NULL)),
  CHECK (delivery_origin IS NULL OR delivery_origin LIKE 'https://%'),
  CHECK ((grant_hash IS NULL) = (grant_until IS NULL)),
  CHECK (grant_hash IS NULL OR (grant_hash ~ '^[a-f0-9]{64}$' AND upload_id IS NOT NULL)),
  UNIQUE (task_id,upload_id)
);
CREATE INDEX video_material_task_upload ON video_task_materials(upload_id) WHERE upload_id IS NOT NULL;
