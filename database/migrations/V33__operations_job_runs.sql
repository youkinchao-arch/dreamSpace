-- Optional operational evidence for scheduled jobs. Business services remain compatible before this migration.
CREATE TABLE IF NOT EXISTS operations_job_runs (
  id uuid PRIMARY KEY,
  service_name varchar(128) NOT NULL,
  job_name varchar(128) NOT NULL,
  instance_id varchar(128) NOT NULL,
  started_at timestamptz NOT NULL,
  finished_at timestamptz,
  status varchar(16) NOT NULL CHECK (status IN ('running','succeeded','failed')),
  duration_ms bigint,
  error_summary varchar(500),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS operations_job_runs_started_idx
  ON operations_job_runs (started_at DESC, service_name, job_name);
