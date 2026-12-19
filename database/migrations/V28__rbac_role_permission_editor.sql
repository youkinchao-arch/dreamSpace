-- Add a dedicated grant for managing role-to-permission mappings.
-- Keep permission administration exclusive to SUPER_ADMIN by default.
INSERT INTO permissions(code, name) VALUES ('access.roles.write', '维护角色权限')
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions(role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'access.roles.write'
WHERE r.code = 'SUPER_ADMIN'
ON CONFLICT DO NOTHING;
