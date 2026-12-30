-- Login credentials are optional for accounts created from a verified external identity.
-- PostgreSQL's existing users_email_uq still enforces case-insensitive email uniqueness.
ALTER TABLE users
  ALTER COLUMN email DROP NOT NULL,
  ALTER COLUMN password_hash DROP NOT NULL,
  ADD CONSTRAINT users_email_credentials_ck CHECK ((email IS NULL) = (password_hash IS NULL));

-- An event is written in the same transaction as the account change. Never store
-- emails, provider subjects, authorization codes, IP addresses or tokens here.
CREATE TABLE user_identity_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES users(id),
  method varchar(32) NOT NULL CHECK (method IN ('email','wechat','phone')),
  action varchar(16) NOT NULL CHECK (action IN ('register','link')),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX user_identity_audits_user_idx ON user_identity_audits(user_id, created_at);
