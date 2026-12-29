-- The existing unique key resolves a subject to its owner. Check the reverse
-- direction under the locked user row without scanning unrelated identities.
CREATE INDEX wechat_account_lookup ON user_auth_identities(user_id)
  WHERE provider IN ('wechat_open','wechat_union');

-- Authentication is deliberately independent of the WeChat payment gateway.
CREATE TABLE system_wechat_login_settings (
  singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
  enabled boolean NOT NULL DEFAULT false,
  website_app_id varchar(64) NOT NULL DEFAULT '',
  website_secret_encrypted text,
  service_app_id varchar(64) NOT NULL DEFAULT '',
  service_secret_encrypted text,
  revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
  updated_by varchar(64),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK ((website_app_id = '' AND website_secret_encrypted IS NULL)
      OR (website_app_id <> '' AND website_secret_encrypted IS NOT NULL)),
  CHECK ((service_app_id = '' AND service_secret_encrypted IS NULL)
      OR (service_app_id <> '' AND service_secret_encrypted IS NOT NULL)),
  CHECK (NOT enabled OR website_app_id <> '' OR service_app_id <> ''),
  CHECK (website_app_id = '' OR website_app_id <> service_app_id)
);
INSERT INTO system_wechat_login_settings DEFAULT VALUES;

-- Store the operator and affected channels, never secrets or encrypted values.
CREATE TABLE wechat_login_setting_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  revision bigint NOT NULL UNIQUE,
  changed_by varchar(64) NOT NULL,
  before_enabled boolean NOT NULL,
  after_enabled boolean NOT NULL,
  website_changed boolean NOT NULL,
  service_changed boolean NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
