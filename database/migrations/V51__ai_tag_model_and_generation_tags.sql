-- AI tag-analysis model settings are deliberately isolated from image-generation routing.
CREATE TABLE ai_tag_model_config (
  id smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
  provider_code varchar(64) NOT NULL DEFAULT '',
  provider_name varchar(128) NOT NULL DEFAULT '',
  provider_model_id varchar(128) NOT NULL DEFAULT '',
  protocol varchar(32) NOT NULL DEFAULT 'openai_chat' CHECK (protocol IN ('openai_chat','custom')),
  base_url text NOT NULL DEFAULT '',
  encrypted_api_key text,
  timeout_ms integer NOT NULL DEFAULT 30000 CHECK (timeout_ms BETWEEN 1000 AND 300000),
  max_retries integer NOT NULL DEFAULT 1 CHECK (max_retries BETWEEN 0 AND 5),
  version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
  updated_by varchar(128),
  updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO ai_tag_model_config(id) VALUES (1);

CREATE TABLE ai_tag_model_configuration_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  changed_by varchar(128),
  before_state jsonb,
  after_state jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE system_tag_analysis_settings (
  id smallint PRIMARY KEY DEFAULT 1 CHECK (id = 1),
  enabled boolean NOT NULL DEFAULT false,
  version bigint NOT NULL DEFAULT 1 CHECK (version > 0),
  updated_by varchar(128),
  updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO system_tag_analysis_settings(id, enabled) VALUES (1, false);
CREATE TABLE system_tag_analysis_setting_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  changed_by varchar(128),
  before_state jsonb,
  after_state jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE inspiration_tags (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  slug varchar(64) NOT NULL UNIQUE,
  name varchar(64) NOT NULL UNIQUE,
  status varchar(16) NOT NULL DEFAULT 'active' CHECK (status IN ('active','disabled')),
  source varchar(16) NOT NULL DEFAULT 'system' CHECK (source IN ('system','admin')),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE inspiration_tag_aliases (
  tag_id uuid NOT NULL REFERENCES inspiration_tags(id),
  alias varchar(64) NOT NULL,
  normalized_alias varchar(64) NOT NULL,
  PRIMARY KEY(tag_id, normalized_alias),
  CONSTRAINT inspiration_tag_alias_normalized_uq UNIQUE(normalized_alias)
);

INSERT INTO inspiration_tags(slug, name) VALUES
  ('design', '设计'),
  ('portrait', '人像'),
  ('anime', '动漫'),
  ('photography', '摄影'),
  ('illustration', '插画');
INSERT INTO inspiration_tag_aliases(tag_id, alias, normalized_alias)
SELECT id, label, lower(label) FROM inspiration_tags t
CROSS JOIN LATERAL unnest(CASE t.slug
  WHEN 'design' THEN ARRAY['design']
  WHEN 'portrait' THEN ARRAY['portrait','人像摄影']
  WHEN 'anime' THEN ARRAY['anime','动画']
  WHEN 'photography' THEN ARRAY['photography','photo']
  WHEN 'illustration' THEN ARRAY['illustration','绘画']
END) AS labels(label);

CREATE TABLE generation_task_tags (
  task_id uuid NOT NULL REFERENCES generation_tasks(id),
  tag_id uuid NOT NULL REFERENCES inspiration_tags(id),
  position smallint NOT NULL CHECK (position BETWEEN 0 AND 4),
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY(task_id, tag_id),
  CONSTRAINT generation_task_tag_position_uq UNIQUE(task_id, position)
);
CREATE INDEX generation_task_tags_tag_idx ON generation_task_tags(tag_id, task_id);
