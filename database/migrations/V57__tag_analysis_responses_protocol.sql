-- Both the model list and its legacy mirror store the active protocol.
-- Preserve existing rows, defaults, credentials, versions and the single-active index.
ALTER TABLE ai_tag_model_config
  DROP CONSTRAINT ai_tag_model_config_protocol_check,
  ADD CONSTRAINT ai_tag_model_config_protocol_check
    CHECK (protocol IN ('openai_chat', 'openai_responses', 'custom'));

ALTER TABLE ai_tag_model_configs
  DROP CONSTRAINT ai_tag_model_configs_protocol_check,
  ADD CONSTRAINT ai_tag_model_configs_protocol_check
    CHECK (protocol IN ('openai_chat', 'openai_responses', 'custom'));
