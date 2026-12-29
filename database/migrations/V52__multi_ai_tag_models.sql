-- Allow multiple AI tag-analysis model configurations while keeping the
-- existing singleton table intact for rollback compatibility.
CREATE TABLE ai_tag_model_configs (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  display_name varchar(128) NOT NULL,
  model_code varchar(64) NOT NULL UNIQUE,
  provider_code varchar(64) NOT NULL,
  provider_name varchar(128) NOT NULL,
  provider_model_id varchar(128) NOT NULL,
  protocol varchar(32) NOT NULL DEFAULT 'openai_chat'
    CHECK (protocol IN ('openai_chat','custom')),
  base_url text NOT NULL,
  encrypted_api_key text,
  timeout_ms integer NOT NULL DEFAULT 30000
    CHECK (timeout_ms BETWEEN 1000 AND 300000),
  max_retries integer NOT NULL DEFAULT 1
    CHECK (max_retries BETWEEN 0 AND 5),
  status varchar(16) NOT NULL DEFAULT 'disabled'
    CHECK (status IN ('active','disabled')),
  version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_by varchar(128),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX ai_tag_model_configs_one_active
  ON ai_tag_model_configs ((status))
  WHERE status = 'active';
CREATE INDEX ai_tag_model_configs_updated_idx
  ON ai_tag_model_configs (updated_at DESC);

CREATE TABLE ai_tag_model_configs_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  model_id uuid REFERENCES ai_tag_model_configs(id) ON DELETE SET NULL,
  model_code varchar(64) NOT NULL,
  changed_by varchar(128),
  before_state jsonb,
  after_state jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ai_tag_model_configs_audits_created_idx
  ON ai_tag_model_configs_audits (created_at DESC);

-- Migrate the original singleton without exposing its encrypted value.
INSERT INTO ai_tag_model_configs (
  display_name, model_code, provider_code, provider_name, provider_model_id,
  protocol, base_url, encrypted_api_key, timeout_ms, max_retries, status,
  version, updated_by, updated_at
)
SELECT
  CASE WHEN trim(provider_name) <> '' THEN trim(provider_name) || ' 标签分析' ELSE 'AI 标签分析' END,
  'AI_TAG_DEFAULT',
  provider_code, provider_name, provider_model_id, protocol, base_url,
  encrypted_api_key, timeout_ms, max_retries,
  CASE WHEN provider_code <> '' AND provider_name <> '' AND provider_model_id <> ''
             AND base_url <> '' AND encrypted_api_key IS NOT NULL
       THEN 'active' ELSE 'disabled' END,
  version, updated_by, updated_at
FROM ai_tag_model_config
WHERE id = 1;
