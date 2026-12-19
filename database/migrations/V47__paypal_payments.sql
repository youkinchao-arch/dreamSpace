ALTER TABLE system_payment_settings DROP CONSTRAINT IF EXISTS system_payment_settings_provider_check;
ALTER TABLE system_payment_settings ADD CONSTRAINT system_payment_settings_provider_check CHECK (provider IN ('epay','stripe','creem','waffo_pancake','waffo','airwallex','paypal'));
ALTER TABLE payment_orders DROP CONSTRAINT IF EXISTS payment_orders_provider_check;
ALTER TABLE payment_orders ADD CONSTRAINT payment_orders_provider_check CHECK (provider IN ('epay','stripe','creem','waffo_pancake','waffo','airwallex','paypal'));
ALTER TABLE payment_events DROP CONSTRAINT IF EXISTS payment_events_provider_check;
ALTER TABLE payment_events ADD CONSTRAINT payment_events_provider_check CHECK (provider IN ('epay','stripe','creem','waffo_pancake','waffo','airwallex','paypal'));

-- Durable per-order coordination; capture IDs remain separate from checkout/order IDs.
CREATE TABLE paypal_payment_operations (
  order_id uuid PRIMARY KEY REFERENCES payment_orders(id),
  create_request_id uuid NOT NULL UNIQUE,
  capture_request_id uuid NOT NULL UNIQUE,
  create_first_at timestamptz,
  capture_first_at timestamptz,
  lease uuid,
  lease_started_at timestamptz,
  approved boolean NOT NULL DEFAULT false,
  state varchar(32) NOT NULL DEFAULT 'creating' CHECK (state IN ('creating','awaiting_approval','confirming','pending','needs_attention','completed','declined','expired')),
  next_attempt_at timestamptz,
  attempts integer NOT NULL DEFAULT 0,
  last_error varchar(128),
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX paypal_operations_due_idx ON paypal_payment_operations(next_attempt_at) WHERE next_attempt_at IS NOT NULL;
