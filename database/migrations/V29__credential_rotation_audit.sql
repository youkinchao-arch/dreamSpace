-- Restrict credential key rotation to the super-admin role and record safe run results.
INSERT INTO permissions(code, name) VALUES ('models.credentials.rotate', '轮换模型凭据加密密钥')
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions(role_id, permission_id)
SELECT r.id, p.id
FROM roles r
JOIN permissions p ON p.code = 'models.credentials.rotate'
WHERE r.code = 'SUPER_ADMIN'
ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS credential_rotation_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  employee_no varchar(64) NOT NULL,
  updated_count integer NOT NULL CHECK (updated_count >= 0),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS credential_rotation_audits_created_idx
  ON credential_rotation_audits(created_at DESC);
