-- Public identity is separate from email/password and must not revoke login sessions.
ALTER TABLE users ADD COLUMN nickname varchar(24);
ALTER TABLE users ADD COLUMN biography varchar(120) NOT NULL DEFAULT '';
ALTER TABLE users ADD COLUMN profile_updated_at timestamptz;

CREATE TABLE user_profile_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES users(id),
  changed_fields text[] NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (changed_fields <@ ARRAY['nickname', 'biography']::text[])
);
CREATE INDEX user_profile_audits_user_idx ON user_profile_audits(user_id, created_at DESC);
CREATE INDEX generation_assets_personal_gallery_idx ON generation_assets(created_at DESC, id DESC)
  WHERE review_status='approved' AND storage_deleted_at IS NULL;
