INSERT INTO permissions(code,name) VALUES
 ('dashboard.read','查看仪表盘'),('users.read','查看用户'),('users.write','维护用户'),
 ('entitlements.read','查看套餐兑换码'),('entitlements.write','维护套餐兑换码'),
 ('generation.read','查看生成与审核'),('generation.write','执行审核'),
 ('models.read','查看模型配置'),('models.write','维护模型配置'),
 ('access.read','查看工号权限'),('access.write','维护工号权限')
ON CONFLICT(code) DO NOTHING;
INSERT INTO role_permissions(role_id,permission_id)
SELECT r.id,p.id FROM roles r CROSS JOIN permissions p WHERE r.code='SUPER_ADMIN'
ON CONFLICT DO NOTHING;
