-- Durable, opt-in delivery queue for operational alerts.
-- It never changes generation, asset, credit, or ledger records.
ALTER TABLE operations_alerts
  ADD COLUMN IF NOT EXISTS notification_epoch bigint NOT NULL DEFAULT 1;

CREATE TABLE IF NOT EXISTS operations_alert_deliveries (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  alert_id uuid NOT NULL REFERENCES operations_alerts(id) ON DELETE CASCADE,
  dedupe_key varchar(320) NOT NULL UNIQUE,
  channel varchar(32) NOT NULL CHECK (channel IN ('webhook')),
  payload jsonb NOT NULL,
  status varchar(20) NOT NULL DEFAULT 'pending'
    CHECK (status IN ('pending','sending','delivered','failed','discarded')),
  attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  next_attempt_at timestamptz NOT NULL DEFAULT now(),
  locked_at timestamptz,
  last_error varchar(1000),
  delivered_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS operations_alert_deliveries_pending_idx
  ON operations_alert_deliveries(status, next_attempt_at, created_at);
CREATE INDEX IF NOT EXISTS operations_alert_deliveries_alert_idx
  ON operations_alert_deliveries(alert_id, created_at DESC);
