INSERT INTO plans (code, name) VALUES
 ('PLAN_10', '10元500点'), ('PLAN_20', '20元1100点'), ('PLAN_50', '50元2500点')
ON CONFLICT (code) DO NOTHING;

INSERT INTO plan_versions (plan_id, version, price_cents, grant_points, status, published_at)
SELECT p.id, 1, v.price_cents, v.grant_points, 'published', now()
FROM plans p
JOIN (VALUES ('PLAN_10',1000,500), ('PLAN_20',2000,1100), ('PLAN_50',5000,2500))
 AS v(code,price_cents,grant_points) ON v.code = p.code
ON CONFLICT (plan_id, version) DO NOTHING;

INSERT INTO roles (code, name) VALUES ('SUPER_ADMIN', '超级管理员')
ON CONFLICT (code) DO NOTHING;
