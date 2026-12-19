ALTER TABLE system_payment_settings
  ADD COLUMN IF NOT EXISTS gateway_configs jsonb NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS payment_methods jsonb NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE system_payment_settings DROP CONSTRAINT IF EXISTS system_payment_settings_provider_check;
ALTER TABLE system_payment_settings ADD CONSTRAINT system_payment_settings_provider_check
  CHECK (provider IN ('epay','stripe','creem','waffo_pancake','waffo','airwallex'));

ALTER TABLE payment_orders DROP CONSTRAINT IF EXISTS payment_orders_provider_check;
ALTER TABLE payment_orders ADD CONSTRAINT payment_orders_provider_check
  CHECK (provider IN ('epay','stripe','creem','waffo_pancake','waffo','airwallex'));

ALTER TABLE payment_events DROP CONSTRAINT IF EXISTS payment_events_provider_check;
ALTER TABLE payment_events ADD CONSTRAINT payment_events_provider_check
  CHECK (provider IN ('epay','stripe','creem','waffo_pancake','waffo','airwallex'));

ALTER TABLE system_payment_settings ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;
ALTER TABLE payment_orders DROP CONSTRAINT IF EXISTS payment_orders_payment_method_check;
ALTER TABLE payment_orders ALTER COLUMN payment_method TYPE varchar(128);
ALTER TABLE payment_orders DROP CONSTRAINT IF EXISTS payment_orders_idempotency_key_key;
CREATE UNIQUE INDEX IF NOT EXISTS payment_orders_user_idempotency_idx ON payment_orders(user_id,idempotency_key);
ALTER TABLE payment_orders
  ADD COLUMN IF NOT EXISTS gateway_snapshot jsonb NOT NULL DEFAULT '{}'::jsonb,
  ADD COLUMN IF NOT EXISTS test_mode boolean NOT NULL DEFAULT true,
  ADD COLUMN IF NOT EXISTS checkout_lease uuid,
  ADD COLUMN IF NOT EXISTS checkout_started_at timestamptz,
  ADD COLUMN IF NOT EXISTS checkout_attempts integer NOT NULL DEFAULT 0;
ALTER TABLE payment_events ADD COLUMN IF NOT EXISTS processed_at timestamptz;
ALTER TABLE payment_orders ADD COLUMN IF NOT EXISTS settled_reference varchar(255);
CREATE UNIQUE INDEX IF NOT EXISTS payment_orders_provider_settled_idx ON payment_orders(provider,settled_reference) WHERE settled_reference IS NOT NULL;
