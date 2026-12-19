-- GPT Image 2 task parameter snapshots and private reference-image metadata.
-- Existing task/ledger/asset rows are intentionally left untouched.
ALTER TABLE generation_tasks
  ADD COLUMN image_parameters jsonb,
  ADD COLUMN request_fingerprint char(64);

ALTER TABLE generation_assets
  ADD COLUMN content_type varchar(32),
  ADD COLUMN pixel_width integer,
  ADD COLUMN pixel_height integer,
  ADD COLUMN byte_size bigint;

ALTER TABLE generation_assets
  ADD CONSTRAINT generation_asset_media_type_ck
    CHECK (content_type IS NULL OR content_type IN ('image/png','image/jpeg','image/webp')),
  ADD CONSTRAINT generation_asset_media_dimensions_ck
    CHECK ((pixel_width IS NULL AND pixel_height IS NULL) OR (pixel_width > 0 AND pixel_height > 0)),
  ADD CONSTRAINT generation_asset_media_size_ck
    CHECK (byte_size IS NULL OR byte_size > 0);

CREATE TABLE generation_reference_uploads (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  reference_key varchar(64) NOT NULL UNIQUE,
  user_id uuid NOT NULL REFERENCES users(id),
  object_key text NOT NULL UNIQUE,
  content_type varchar(32) NOT NULL CHECK (content_type IN ('image/png','image/jpeg','image/webp')),
  pixel_width integer NOT NULL CHECK (pixel_width > 0),
  pixel_height integer NOT NULL CHECK (pixel_height > 0),
  byte_size bigint NOT NULL CHECK (byte_size > 0 AND byte_size <= 49000000),
  sha256 char(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz DEFAULT (now() + interval '24 hours'),
  deleted_at timestamptz,
  cleanup_attempts integer NOT NULL DEFAULT 0,
  cleanup_next_attempt_at timestamptz,
  cleanup_last_error varchar(256),
  CONSTRAINT generation_reference_key_ck CHECK (reference_key ~ '^reference/[0-9a-f-]{36}$')
);
CREATE INDEX generation_reference_expiry_idx
  ON generation_reference_uploads(expires_at, cleanup_next_attempt_at)
  WHERE deleted_at IS NULL;
CREATE INDEX generation_reference_owner_idx
  ON generation_reference_uploads(user_id, created_at DESC)
  WHERE deleted_at IS NULL;
