-- Short-lived result only. No backfill: an old 2xx is not evidence of a downloadable image.
CREATE TABLE generation_image_receipts (
  task_id uuid PRIMARY KEY,
  attempt_no integer NOT NULL,
  encrypted_result text,
  state varchar(16) NOT NULL DEFAULT 'received',
  failure_code varchar(40),
  auto_tries smallint NOT NULL DEFAULT 0 CHECK (auto_tries BETWEEN 0 AND 3),
  manual_tries smallint NOT NULL DEFAULT 0 CHECK (manual_tries BETWEEN 0 AND 2),
  revision integer NOT NULL DEFAULT 0 CHECK (revision >= 0),
  retry_at timestamptz NOT NULL DEFAULT now(),
  lease uuid,
  lease_until timestamptz,
  requested_by varchar(128),
  requested_at timestamptz,
  received_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT image_receipt_attempt_fk FOREIGN KEY(task_id,attempt_no) REFERENCES task_attempts(task_id,attempt_no),
  CONSTRAINT image_receipt_state_ck CHECK (
    state IN ('received','waiting','queued','fetching','downloaded','expired') AND
    (state IN ('downloaded','expired')) = (encrypted_result IS NULL) AND
    (encrypted_result IS NULL OR (length(encrypted_result) BETWEEN 32 AND 400000 AND encrypted_result ~ '^v[12]:')) AND
    (state = 'fetching') = (lease IS NOT NULL) AND (lease IS NULL) = (lease_until IS NULL) AND
    (requested_at IS NULL) = (requested_by IS NULL) AND (state <> 'queued' OR requested_by IS NOT NULL)
  ),
  CONSTRAINT image_receipt_failure_ck CHECK (failure_code IN
    ('dns','dns_virtual','unsafe_host','timeout','tls','http','network','format','size','storage','receipt','interrupted')
    OR failure_code ~ '^http_[1-5][0-9]{2}$')
);
