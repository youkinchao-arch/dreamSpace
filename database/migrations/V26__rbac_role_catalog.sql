-- Commercial RBAC role catalog. Existing SUPER_ADMIN remains unchanged.
-- Role assignments are administrator metadata and do not alter business ledgers.
INSERT INTO roles (code, name) VALUES
  ('OPS_ADMIN', '运营管理员'),
  ('CONTENT_REVIEWER', '内容审核员'),
  ('MODEL_OPERATOR', '模型运维员'),
  ('FINANCE_OPERATOR', '财务运营员')
ON CONFLICT (code) DO UPDATE SET name = EXCLUDED.name;

INSERT INTO role_permissions(role_id, permission_id)
SELECT r.id, p.id
FROM (VALUES
  ('OPS_ADMIN', 'dashboard.read'), ('OPS_ADMIN', 'users.read'), ('OPS_ADMIN', 'users.write'),
  ('OPS_ADMIN', 'entitlements.read'), ('OPS_ADMIN', 'entitlements.write'),
  ('OPS_ADMIN', 'generation.read'), ('OPS_ADMIN', 'operations.read'), ('OPS_ADMIN', 'operations.write'),
  ('CONTENT_REVIEWER', 'generation.read'), ('CONTENT_REVIEWER', 'generation.write'),
  ('MODEL_OPERATOR', 'models.read'), ('MODEL_OPERATOR', 'models.write'), ('MODEL_OPERATOR', 'operations.read'),
  ('FINANCE_OPERATOR', 'dashboard.read'), ('FINANCE_OPERATOR', 'users.read'),
  ('FINANCE_OPERATOR', 'entitlements.read'), ('FINANCE_OPERATOR', 'entitlements.write'),
  ('FINANCE_OPERATOR', 'operations.read')
) AS mapping(role_code, permission_code)
JOIN roles r ON r.code = mapping.role_code
JOIN permissions p ON p.code = mapping.permission_code
ON CONFLICT DO NOTHING;
