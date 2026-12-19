-- Persist operational conditions found by the admin runtime-health refresh.
-- This table is append-safe for business data: it never changes tasks or ledgers.
CREATE TABLE IF NOT EXISTS operations_alerts (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  dedupe_key varchar(240) NOT NULL UNIQUE,
  code varchar(80) NOT NULL,
  severity varchar(16) NOT NULL CHECK (severity IN ('critical','warning','info')),
  title varchar(240) NOT NULL,
  detail text NOT NULL,
  status varchar(20) NOT NULL DEFAULT 'open' CHECK (status IN ('open','acknowledged','resolved')),
  occurrence_count bigint NOT NULL DEFAULT 1 CHECK (occurrence_count > 0),
  first_seen_at timestamptz NOT NULL DEFAULT now(),
  last_seen_at timestamptz NOT NULL DEFAULT now(),
  acknowledged_at timestamptz,
  acknowledged_by varchar(120),
  resolved_at timestamptz,
  resolved_by varchar(120),
  metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS operations_alerts_status_seen_idx
  ON operations_alerts(status, last_seen_at DESC);
CREATE INDEX IF NOT EXISTS operations_alerts_severity_seen_idx
  ON operations_alerts(severity, last_seen_at DESC);
