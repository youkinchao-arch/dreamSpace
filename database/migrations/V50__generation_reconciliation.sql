-- Only the new worker schedules automatic checks. Existing reservations require
-- an explicit, audited decision and must not be swept by an upgrade.
CREATE TABLE generation_reconciliations (
  task_id uuid PRIMARY KEY REFERENCES generation_tasks(id),
  started_at timestamptz NOT NULL DEFAULT now(),
  deadline_at timestamptz,
  invalid_html boolean NOT NULL DEFAULT false,
  next_check_at timestamptz,
  issue varchar(32) CHECK (issue IN ('storage','ledger','assets')),
  resolution varchar(32) CHECK (resolution IN ('invalid_html','timeout','manual','recovered')),
  resolved_at timestamptz,
  operator_no varchar(128),
  reason varchar(300),
  released_points bigint CHECK (released_points >= 0),
  CONSTRAINT generation_reconciliation_lifecycle_ck CHECK (
    (resolution IS NULL AND resolved_at IS NULL AND deadline_at IS NOT NULL AND next_check_at IS NOT NULL)
    OR (resolution IS NOT NULL AND resolved_at IS NOT NULL AND next_check_at IS NULL)
  ),
  CONSTRAINT generation_reconciliation_manual_ck CHECK (
    resolution IS DISTINCT FROM 'manual' OR (operator_no IS NOT NULL AND length(trim(reason)) > 0 AND reason IS NOT NULL)
  )
);

CREATE INDEX generation_reconciliations_due_idx ON generation_reconciliations(next_check_at,task_id)
  WHERE resolved_at IS NULL;
