-- One visible image offer per model. V59 draft versions and their prices remain immutable.
DROP INDEX IF EXISTS model_one_active;
ALTER TABLE model_providers DROP CONSTRAINT IF EXISTS model_providers_protocol_check;
ALTER TABLE model_providers ADD CONSTRAINT model_providers_protocol_check
  CHECK (protocol IN ('openai_images','bailian_images','xai_images','custom'));
ALTER TABLE model_endpoints DROP CONSTRAINT IF EXISTS model_endpoints_protocol_check;
ALTER TABLE model_endpoints ADD CONSTRAINT model_endpoints_protocol_check
  CHECK (protocol IN ('openai_images','bailian_images','xai_images','custom'));

CREATE TABLE image_publications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_id uuid NOT NULL UNIQUE REFERENCES models(id),
    draft_id uuid UNIQUE REFERENCES model_drafts(id),
    current_version integer NOT NULL CHECK (current_version>0),
    sale_revision bigint NOT NULL DEFAULT 1 CHECK (sale_revision>0),
    enabled boolean NOT NULL DEFAULT true,
    UNIQUE (id,model_id)
);

CREATE TABLE image_publication_versions (
    publication_id uuid NOT NULL REFERENCES image_publications(id),
    version integer NOT NULL CHECK (version>0),
    draft_id uuid,
    draft_version integer,
    display_name varchar(128) NOT NULL CHECK (length(trim(display_name))>0),
    adapter varchar(32) NOT NULL CHECK (adapter IN ('gpt_image_2','qwen_image_3')),
    provider_code varchar(64) NOT NULL,
    provider_model_id varchar(128) NOT NULL,
    reference_image boolean NOT NULL,
    sort_order integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_by varchar(128) NOT NULL,
    PRIMARY KEY (publication_id,version),
    FOREIGN KEY(draft_id,draft_version) REFERENCES model_draft_versions(draft_id,version) MATCH FULL,
    CHECK ((adapter='gpt_image_2' AND provider_model_id='gpt-image-2' AND draft_id IS NULL)
        OR (adapter='qwen_image_3' AND provider_model_id='qwen-image-3.0-pro' AND draft_id IS NOT NULL))
);
ALTER TABLE image_publications ADD CONSTRAINT image_current_version_fk
    FOREIGN KEY(id,current_version) REFERENCES image_publication_versions(publication_id,version)
    DEFERRABLE INITIALLY DEFERRED;

-- Endpoint identity remains stable for per-node concurrency. Never resolve an accepted
-- job through the endpoint's mutable address, current credential or enabled flag.
CREATE TABLE image_publication_nodes (
    publication_id uuid NOT NULL,
    version integer NOT NULL,
    endpoint_id uuid NOT NULL REFERENCES model_endpoints(id),
    role varchar(16) NOT NULL CHECK (role IN ('primary','backup')),
    protocol varchar(32) NOT NULL CHECK (protocol IN ('openai_images','bailian_images')),
    base_url text NOT NULL,
    credential_id uuid NOT NULL REFERENCES provider_credentials(id),
    timeout_ms integer NOT NULL CHECK(timeout_ms BETWEEN 1000 AND 300000),
    max_retries integer NOT NULL CHECK(max_retries BETWEEN 0 AND 5),
    PRIMARY KEY(publication_id,version,role),
    UNIQUE(publication_id,version,endpoint_id),
    FOREIGN KEY(publication_id,version) REFERENCES image_publication_versions(publication_id,version)
);
CREATE INDEX image_publication_credential_idx ON image_publication_nodes(credential_id);

CREATE TABLE image_catalog (
    singleton boolean PRIMARY KEY DEFAULT true CHECK(singleton),
    revision bigint NOT NULL DEFAULT 1,
    default_id uuid REFERENCES image_publications(id),
    legacy_id uuid REFERENCES image_publications(id)
);
CREATE TABLE image_publication_audits (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    publication_id uuid NOT NULL REFERENCES image_publications(id),
    actor varchar(128) NOT NULL, request_id uuid NOT NULL,
    operation varchar(24) NOT NULL, request_digest char(64) NOT NULL,
    before_state jsonb NOT NULL, after_state jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(actor,request_id)
);
CREATE INDEX image_publication_audits_time ON image_publication_audits(created_at DESC,id);
ALTER TABLE model_configuration_audits ADD COLUMN request_id uuid,
    ADD COLUMN request_digest char(64), ADD COLUMN mutation_receipt jsonb,
    ADD CONSTRAINT model_configuration_mutation_ck CHECK (
      (request_id IS NULL AND request_digest IS NULL AND mutation_receipt IS NULL) OR
      (changed_by IS NOT NULL AND request_id IS NOT NULL AND request_digest IS NOT NULL AND mutation_receipt IS NOT NULL));
CREATE UNIQUE INDEX model_configuration_mutation_uk ON model_configuration_audits(changed_by,request_id)
    WHERE request_id IS NOT NULL;
ALTER TABLE model_draft_versions ADD COLUMN price_approved_by varchar(128),
    ADD COLUMN price_scope_digest char(64),
    ADD CONSTRAINT image_price_approval_ck CHECK ((price_approved_by IS NULL)=(price_scope_digest IS NULL));

ALTER TABLE generation_tasks
    ADD COLUMN image_publication_id uuid,
    ADD COLUMN image_publication_version integer,
    ADD COLUMN image_model_name varchar(128),
    ADD COLUMN image_quote_id uuid,
    ADD COLUMN image_pricing_snapshot jsonb,
    ADD CONSTRAINT generation_image_version_fk FOREIGN KEY(image_publication_id,image_publication_version)
        REFERENCES image_publication_versions(publication_id,version) MATCH FULL,
    ADD CONSTRAINT generation_image_snapshot_ck CHECK (
        (image_publication_id IS NULL AND image_model_name IS NULL AND image_quote_id IS NULL AND image_pricing_snapshot IS NULL)
        OR (image_publication_id IS NOT NULL AND image_model_name IS NOT NULL AND image_pricing_snapshot IS NOT NULL
            AND jsonb_typeof(image_pricing_snapshot)='object'
            AND image_pricing_snapshot ?& ARRAY['mode','source','points','total','spec','count','promotion','revision']
            AND (image_pricing_snapshot->>'points')::integer=image_cost_points
            AND (image_pricing_snapshot->>'count')::integer=image_count
            AND (image_pricing_snapshot->>'total')::bigint=reserved_points
            AND reserved_points=image_cost_points::bigint*image_count));
CREATE UNIQUE INDEX generation_image_quote_uq ON generation_tasks(image_quote_id) WHERE image_quote_id IS NOT NULL;
CREATE INDEX generation_publication_inflight ON generation_tasks(image_publication_id,status)
    WHERE image_publication_id IS NOT NULL;

ALTER TABLE task_attempts
    ADD COLUMN image_publication_id uuid,
    ADD COLUMN image_publication_version integer,
    ADD CONSTRAINT attempt_published_node_fk FOREIGN KEY(image_publication_id,image_publication_version,model_endpoint_id)
        REFERENCES image_publication_nodes(publication_id,version,endpoint_id),
    ADD CONSTRAINT attempt_published_node_ck CHECK ((image_publication_id IS NULL AND image_publication_version IS NULL)
        OR (image_publication_id IS NOT NULL AND image_publication_version IS NOT NULL AND model_endpoint_id IS NOT NULL));
ALTER TABLE generation_tasks ADD CONSTRAINT generation_image_task_version_uq UNIQUE(id,image_publication_id,image_publication_version);
ALTER TABLE task_attempts ADD CONSTRAINT attempt_published_task_fk FOREIGN KEY(task_id,image_publication_id,image_publication_version)
    REFERENCES generation_tasks(id,image_publication_id,image_publication_version);

-- The V9 placeholder has no endpoints. Only migrate the route that V59 could serve;
-- refuse to guess the model for existing queued/in-flight work.
DO $$
DECLARE existing uuid;
BEGIN
  IF EXISTS (SELECT 1 FROM generation_tasks WHERE status IN ('queued','running','reviewing','reconciliation_required')) THEN
    RAISE EXCEPTION 'V60: drain generation, review and reconciliation before upgrading';
  END IF;
  INSERT INTO image_publications(model_id,current_version)
    SELECT m.id,1 FROM models m
    JOIN model_providers p ON p.id=m.provider_id AND p.status='active'
    JOIN model_endpoints e ON e.model_id=m.id AND e.enabled
    LEFT JOIN provider_credentials c ON c.id=e.credential_id AND c.provider_id=p.id AND c.status='active'
    WHERE m.status='active' AND m.provider_model_id='gpt-image-2'
    GROUP BY m.id HAVING bool_or(e.role='primary')
        AND bool_and(e.protocol='openai_images' AND coalesce(c.encrypted_secret,'')<>''
          AND e.base_url ~* '^https?://[^/?#@[:space:]]+(/[^?#[:space:]]*)?$')
    RETURNING id INTO existing;
  IF existing IS NULL AND EXISTS (SELECT 1 FROM models m WHERE m.status='active'
      AND NOT (m.code='IMAGE_DEFAULT' AND m.provider_model_id='请在管理端配置'
        AND NOT EXISTS(SELECT 1 FROM model_endpoints e WHERE e.model_id=m.id))) THEN
    RAISE EXCEPTION 'V60: active image configuration cannot be migrated; inspect protocol, primary, addresses and credentials';
  END IF;
  IF existing IS NOT NULL THEN
    INSERT INTO image_publication_versions(publication_id,version,display_name,adapter,provider_code,
        provider_model_id,reference_image,published_by)
      SELECT existing,1,'GPT Image 2','gpt_image_2',p.code,m.provider_model_id,
             coalesce((m.capabilities->>'referenceImage')::boolean,false),'upgrade-v60'
      FROM image_publications a JOIN models m ON m.id=a.model_id JOIN model_providers p ON p.id=m.provider_id
      WHERE a.id=existing;
    INSERT INTO image_publication_nodes(publication_id,version,endpoint_id,role,protocol,base_url,
        credential_id,timeout_ms,max_retries)
      SELECT existing,1,e.id,e.role,e.protocol,e.base_url,e.credential_id,e.timeout_ms,e.max_retries
      FROM image_publications a JOIN model_endpoints e ON a.model_id=e.model_id AND e.enabled WHERE a.id=existing;
  END IF;
  INSERT INTO image_catalog(singleton,default_id,legacy_id) VALUES(true,existing,existing);
END $$;
