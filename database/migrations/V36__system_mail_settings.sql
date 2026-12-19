CREATE TABLE IF NOT EXISTS system_mail_settings (
  id smallint PRIMARY KEY CHECK (id = 1),
  smtp_host varchar(255) NOT NULL DEFAULT '',
  smtp_port integer NOT NULL DEFAULT 587 CHECK (smtp_port BETWEEN 1 AND 65535),
  smtp_username varchar(320) NOT NULL DEFAULT '',
  encrypted_password text,
  from_email varchar(320) NOT NULL DEFAULT '',
  from_name varchar(120) NOT NULL DEFAULT '',
  tls_mode varchar(16) NOT NULL DEFAULT 'starttls' CHECK (tls_mode IN ('none','starttls','ssl')),
  updated_by varchar(64),
  updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO system_mail_settings(id) VALUES (1) ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS system_email_templates (
  event varchar(64) NOT NULL CHECK (event = 'verification_code'),
  language varchar(8) NOT NULL CHECK (language IN ('zh-CN','en')),
  subject varchar(200) NOT NULL,
  html_body text NOT NULL,
  updated_by varchar(64),
  updated_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (event, language)
);

INSERT INTO system_email_templates(event,language,subject,html_body) VALUES
('verification_code','zh-CN','{{site_name}} 邮箱验证码',
'<!doctype html><html><body style="margin:0;background:#f4f7f8;font-family:Arial,sans-serif;color:#25313b"><div style="max-width:560px;margin:32px auto;background:#fff;border:1px solid #e3e9eb;border-radius:12px;overflow:hidden"><div style="padding:24px 30px;background:#168875;color:#fff;font-size:22px;font-weight:700">{{site_name}}</div><div style="padding:30px"><h1 style="font-size:22px;margin:0 0 20px">邮箱验证码</h1><p style="line-height:1.7">您好，您正在注册账号。请输入以下验证码完成验证：</p><div style="margin:24px 0;padding:18px;background:#f1f8f6;border-radius:8px;text-align:center;font-size:32px;font-weight:700;letter-spacing:6px;color:#146f61">{{code}}</div><p style="line-height:1.7;color:#66727d">验证码 {{expire_minutes}} 分钟内有效。若非本人操作，请忽略此邮件。</p></div></div></body></html>'),
('verification_code','en','{{site_name}} email verification code',
'<!doctype html><html><body style="margin:0;background:#f4f7f8;font-family:Arial,sans-serif;color:#25313b"><div style="max-width:560px;margin:32px auto;background:#fff;border:1px solid #e3e9eb;border-radius:12px;overflow:hidden"><div style="padding:24px 30px;background:#168875;color:#fff;font-size:22px;font-weight:700">{{site_name}}</div><div style="padding:30px"><h1 style="font-size:22px;margin:0 0 20px">Email verification code</h1><p style="line-height:1.7">Use this code to verify your email address:</p><div style="margin:24px 0;padding:18px;background:#f1f8f6;border-radius:8px;text-align:center;font-size:32px;font-weight:700;letter-spacing:6px;color:#146f61">{{code}}</div><p style="line-height:1.7;color:#66727d">This code expires in {{expire_minutes}} minutes. Ignore this email if you did not request it.</p></div></div></body></html>')
ON CONFLICT(event,language) DO NOTHING;

INSERT INTO permissions(code,name) VALUES
 ('system_settings.read','查看系统配置'),('system_settings.write','维护系统配置')
ON CONFLICT(code) DO NOTHING;

INSERT INTO role_permissions(role_id,permission_id)
SELECT r.id,p.id FROM roles r CROSS JOIN permissions p
WHERE r.code='SUPER_ADMIN' AND p.code IN ('system_settings.read','system_settings.write')
ON CONFLICT DO NOTHING;
