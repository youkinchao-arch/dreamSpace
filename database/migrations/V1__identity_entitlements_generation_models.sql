-- PostgreSQL 15+. Immutable business evidence is retained.
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE users (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), email varchar(320) NOT NULL,
 password_hash text NOT NULL, status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','banned','disabled')),
 banned_until timestamptz, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX users_email_uq ON users (lower(email));
CREATE TABLE user_auth_identities (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES users(id),
 provider varchar(32) NOT NULL, provider_subject varchar(255) NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 CONSTRAINT user_identity_uq UNIQUE (provider, provider_subject)
);
CREATE TABLE agreement_acceptances (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES users(id), agreement_version varchar(64) NOT NULL,
 accepted_at timestamptz NOT NULL DEFAULT now(), ip inet, CONSTRAINT agreement_acceptance_uq UNIQUE (user_id, agreement_version)
);
CREATE TABLE admin_users (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), employee_no varchar(64) NOT NULL UNIQUE, display_name varchar(128) NOT NULL,
 password_hash text NOT NULL, email varchar(320), status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
 last_login_at timestamptz, created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE roles (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code varchar(64) NOT NULL UNIQUE, name varchar(128) NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE permissions (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code varchar(128) NOT NULL UNIQUE, name varchar(128) NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE admin_user_roles (admin_user_id uuid NOT NULL REFERENCES admin_users(id), role_id uuid NOT NULL REFERENCES roles(id), PRIMARY KEY (admin_user_id, role_id));
CREATE TABLE role_permissions (role_id uuid NOT NULL REFERENCES roles(id), permission_id uuid NOT NULL REFERENCES permissions(id), PRIMARY KEY (role_id, permission_id));

CREATE TABLE plans (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code varchar(32) NOT NULL UNIQUE, name varchar(128) NOT NULL, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE plan_versions (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), plan_id uuid NOT NULL REFERENCES plans(id), version integer NOT NULL,
 price_cents integer NOT NULL CHECK (price_cents > 0), grant_points integer NOT NULL CHECK (grant_points > 0),
 expires_at timestamptz NOT NULL DEFAULT TIMESTAMPTZ '2099-12-31 23:59:59+08',
 status varchar(16) NOT NULL DEFAULT 'draft' CHECK (status IN ('draft','published','off_shelf')),
 created_at timestamptz NOT NULL DEFAULT now(), published_at timestamptz,
 CONSTRAINT plan_version_uq UNIQUE (plan_id, version), CONSTRAINT plan_version_deadline_ck CHECK (expires_at = TIMESTAMPTZ '2099-12-31 23:59:59+08')
);
CREATE UNIQUE INDEX plan_one_published_version ON plan_versions(plan_id) WHERE status = 'published';
CREATE TABLE redemption_batches (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), plan_version_id uuid NOT NULL REFERENCES plan_versions(id), batch_no varchar(64) NOT NULL UNIQUE,
 quantity integer NOT NULL CHECK (quantity > 0), created_by uuid REFERENCES admin_users(id), created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE redemption_codes (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), batch_id uuid NOT NULL REFERENCES redemption_batches(id), plan_version_id uuid NOT NULL REFERENCES plan_versions(id),
 code_fingerprint char(64) NOT NULL UNIQUE, code_slow_hash text NOT NULL, status varchar(16) NOT NULL DEFAULT 'available' CHECK (status IN ('available','allocated','redeemed','void')),
 expires_at timestamptz NOT NULL DEFAULT TIMESTAMPTZ '2099-12-31 23:59:59+08', external_order_no varchar(128), allocated_at timestamptz, redeemed_at timestamptz,
 CONSTRAINT redemption_code_deadline_ck CHECK (expires_at = TIMESTAMPTZ '2099-12-31 23:59:59+08'), CONSTRAINT redemption_order_uq UNIQUE (external_order_no)
);
CREATE INDEX redemption_available_idx ON redemption_codes(plan_version_id, id) WHERE status = 'available';
CREATE TABLE subscriptions (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES users(id), plan_version_id uuid NOT NULL REFERENCES plan_versions(id),
 plan_code_snapshot varchar(32) NOT NULL, price_cents integer NOT NULL CHECK (price_cents > 0), granted_points integer NOT NULL CHECK (granted_points > 0),
 used_points integer NOT NULL DEFAULT 0 CHECK (used_points >= 0 AND used_points <= granted_points), expires_at timestamptz NOT NULL DEFAULT TIMESTAMPTZ '2099-12-31 23:59:59+08',
 status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','exhausted','expired','refunded')), created_at timestamptz NOT NULL DEFAULT now(),
 CONSTRAINT subscription_deadline_ck CHECK (expires_at = TIMESTAMPTZ '2099-12-31 23:59:59+08')
);
CREATE TABLE redemption_records (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code_id uuid NOT NULL UNIQUE REFERENCES redemption_codes(id), user_id uuid NOT NULL REFERENCES users(id), subscription_id uuid NOT NULL UNIQUE REFERENCES subscriptions(id), redeemed_at timestamptz NOT NULL DEFAULT now());

CREATE TABLE credit_accounts (user_id uuid PRIMARY KEY REFERENCES users(id), available_points bigint NOT NULL DEFAULT 0 CHECK (available_points >= 0), frozen_points bigint NOT NULL DEFAULT 0 CHECK (frozen_points >= 0), updated_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE credit_grants (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), subscription_id uuid NOT NULL REFERENCES subscriptions(id), user_id uuid NOT NULL REFERENCES users(id), granted_points bigint NOT NULL CHECK (granted_points > 0), consumed_points bigint NOT NULL DEFAULT 0 CHECK (consumed_points >= 0 AND consumed_points <= granted_points), created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE credit_transactions (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES users(id), task_id uuid, type varchar(16) NOT NULL CHECK (type IN ('reserve','charge','release','refund','adjustment')), points bigint NOT NULL CHECK (points > 0), idempotency_key varchar(128) NOT NULL UNIQUE, created_at timestamptz NOT NULL DEFAULT now());
CREATE UNIQUE INDEX credit_task_action_uq ON credit_transactions(task_id, type) WHERE task_id IS NOT NULL;
CREATE TABLE credit_allocations (transaction_id uuid NOT NULL REFERENCES credit_transactions(id), grant_id uuid NOT NULL REFERENCES credit_grants(id), points bigint NOT NULL CHECK (points > 0), PRIMARY KEY (transaction_id, grant_id));

CREATE TABLE generation_sessions (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE generation_tasks (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), session_id uuid REFERENCES generation_sessions(id), user_id uuid NOT NULL REFERENCES users(id), idempotency_key varchar(128) NOT NULL,
 prompt text NOT NULL, aspect_ratio varchar(16) NOT NULL, resolution varchar(16) NOT NULL, image_count integer NOT NULL CHECK (image_count BETWEEN 1 AND 8),
 status varchar(24) NOT NULL DEFAULT 'queued' CHECK (status IN ('queued','running','reviewing','succeeded','partially_succeeded','failed','rejected','cancelled')),
 reserved_points bigint NOT NULL DEFAULT 0 CHECK (reserved_points >= 0), charged_points bigint NOT NULL DEFAULT 0 CHECK (charged_points >= 0 AND charged_points <= reserved_points), created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now(),
 CONSTRAINT generation_task_idempotency_uq UNIQUE (user_id, idempotency_key)
);
ALTER TABLE credit_transactions ADD CONSTRAINT credit_transaction_task_fk FOREIGN KEY (task_id) REFERENCES generation_tasks(id);
CREATE TABLE task_attempts (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), task_id uuid NOT NULL REFERENCES generation_tasks(id), attempt_no integer NOT NULL CHECK (attempt_no > 0), node_role varchar(16) NOT NULL CHECK (node_role IN ('primary','backup')), provider_code varchar(64) NOT NULL, provider_model_id varchar(128) NOT NULL, request_snapshot jsonb NOT NULL, response_status integer, error_type varchar(64), duration_ms integer, created_at timestamptz NOT NULL DEFAULT now(), CONSTRAINT task_attempt_uq UNIQUE (task_id, attempt_no));
CREATE TABLE generation_assets (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), task_id uuid NOT NULL REFERENCES generation_tasks(id), asset_index integer NOT NULL CHECK (asset_index >= 0), object_key text NOT NULL UNIQUE, review_status varchar(16) NOT NULL DEFAULT 'pending' CHECK (review_status IN ('pending','approved','rejected')), reviewed_at timestamptz, expires_at timestamptz NOT NULL DEFAULT TIMESTAMPTZ '2099-12-31 23:59:59+08', created_at timestamptz NOT NULL DEFAULT now(), CONSTRAINT generation_asset_uq UNIQUE (task_id, asset_index), CONSTRAINT generation_asset_deadline_ck CHECK (expires_at = TIMESTAMPTZ '2099-12-31 23:59:59+08'));

CREATE TABLE model_providers (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code varchar(64) NOT NULL UNIQUE, name varchar(128) NOT NULL, protocol varchar(32) NOT NULL CHECK (protocol IN ('openai_images','xai_images','custom')), status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')), created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE provider_credentials (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), provider_id uuid NOT NULL REFERENCES model_providers(id), encrypted_secret text NOT NULL, fingerprint char(64) NOT NULL, status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')), last_verified_at timestamptz, created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE models (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), provider_id uuid NOT NULL REFERENCES model_providers(id), code varchar(64) NOT NULL UNIQUE, display_name varchar(128) NOT NULL, provider_model_id varchar(128) NOT NULL, capabilities jsonb NOT NULL DEFAULT '{}'::jsonb, status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')), created_at timestamptz NOT NULL DEFAULT now());
CREATE TABLE model_endpoints (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), model_id uuid NOT NULL REFERENCES models(id), credential_id uuid REFERENCES provider_credentials(id), role varchar(16) NOT NULL CHECK (role IN ('primary','backup')), node_name varchar(128) NOT NULL, protocol varchar(32) NOT NULL CHECK (protocol IN ('openai_images','xai_images','custom')), base_url text NOT NULL, timeout_ms integer NOT NULL DEFAULT 30000 CHECK (timeout_ms BETWEEN 1000 AND 300000), max_retries integer NOT NULL DEFAULT 1 CHECK (max_retries BETWEEN 0 AND 5), health_status varchar(16) NOT NULL DEFAULT 'unknown' CHECK (health_status IN ('unknown','healthy','unhealthy')), last_checked_at timestamptz, last_failure_reason text, enabled boolean NOT NULL DEFAULT true, created_at timestamptz NOT NULL DEFAULT now(), CONSTRAINT model_endpoint_role_uq UNIQUE (model_id, role), CONSTRAINT model_endpoint_protocol_ck CHECK ((protocol = 'custom') OR (credential_id IS NOT NULL))
);
CREATE UNIQUE INDEX model_one_enabled_primary ON model_endpoints(model_id) WHERE role = 'primary' AND enabled;
CREATE UNIQUE INDEX model_one_enabled_backup ON model_endpoints(model_id) WHERE role = 'backup' AND enabled;
ALTER TABLE task_attempts ADD COLUMN model_endpoint_id uuid REFERENCES model_endpoints(id);
