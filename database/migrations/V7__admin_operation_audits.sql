CREATE TABLE IF NOT EXISTS admin_operation_audits (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 employee_no varchar(64) NOT NULL,
 http_method varchar(16) NOT NULL,
 path varchar(512) NOT NULL,
 status integer NOT NULL,
 request_id varchar(128),
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS admin_operation_audits_created_idx ON admin_operation_audits(created_at DESC);
