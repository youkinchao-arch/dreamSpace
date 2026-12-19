-- Stable internal model slot shown in the existing management "模型配置" module.
-- Provider credentials and primary/backup endpoints remain empty until an operator
-- enters real vendor values; no secret or fake endpoint is seeded.
INSERT INTO model_providers (code, name, protocol, status)
VALUES ('OPENAI', 'OpenAI', 'openai_images', 'active')
ON CONFLICT (code) DO NOTHING;

INSERT INTO models (provider_id, code, display_name, provider_model_id, capabilities, status)
SELECT p.id, 'IMAGE_DEFAULT', '平台图片生成', '请在管理端配置',
       '{"sizes":["2K","4K"],"ratios":["1:1","3:4","4:3","16:9"],"maxCount":4}'::jsonb,
       'active'
FROM model_providers p
WHERE p.code = 'OPENAI'
ON CONFLICT (code) DO NOTHING;
