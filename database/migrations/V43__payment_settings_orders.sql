CREATE TABLE IF NOT EXISTS system_payment_settings (
  id smallint PRIMARY KEY CHECK (id = 1),
  enabled boolean NOT NULL DEFAULT false,
  provider varchar(16) NOT NULL DEFAULT 'stripe' CHECK (provider IN ('stripe','airwallex')),
  test_mode boolean NOT NULL DEFAULT true,
  merchant_region varchar(32) NOT NULL DEFAULT '',
  currency varchar(3) NOT NULL DEFAULT 'CNY' CHECK (currency IN ('CNY')),
  stripe_encrypted_secret text,
  stripe_encrypted_webhook_secret text,
  airwallex_encrypted_client_id text,
  airwallex_encrypted_client_secret text,
  airwallex_encrypted_webhook_secret text,
  success_url varchar(500) NOT NULL DEFAULT '',
  cancel_url varchar(500) NOT NULL DEFAULT '',
  updated_by varchar(64),
  updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO system_payment_settings(id) VALUES (1) ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS payment_orders (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES users(id),
  plan_version_id uuid NOT NULL REFERENCES plan_versions(id),
  provider varchar(16) NOT NULL CHECK (provider IN ('stripe','airwallex')),
  currency varchar(3) NOT NULL CHECK (currency IN ('CNY')),
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  granted_points bigint NOT NULL CHECK (granted_points > 0),
  status varchar(24) NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','payment_processing','paid','credited','failed','cancelled','refund_requested','refunded','refund_failed')),
  provider_order_id varchar(255) UNIQUE,
  idempotency_key varchar(128) NOT NULL UNIQUE,
  credit_transaction_id uuid UNIQUE REFERENCES credit_transactions(id),
  checkout_url varchar(2000),
  failure_reason text,
  created_at timestamptz NOT NULL DEFAULT now(),
  paid_at timestamptz,
  credited_at timestamptz,
  updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS payment_orders_user_created_idx ON payment_orders(user_id,created_at DESC);

CREATE TABLE IF NOT EXISTS payment_events (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  provider varchar(16) NOT NULL CHECK (provider IN ('stripe','airwallex')),
  event_id varchar(255) NOT NULL,
  order_id uuid REFERENCES payment_orders(id),
  event_type varchar(128) NOT NULL,
  payload jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE(provider,event_id)
);

CREATE TABLE IF NOT EXISTS payment_refunds (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  payment_order_id uuid NOT NULL UNIQUE REFERENCES payment_orders(id),
  user_id uuid NOT NULL REFERENCES users(id),
  status varchar(24) NOT NULL DEFAULT 'requested' CHECK (status IN ('requested','processing','refunded','rejected','failed')),
  amount_minor bigint NOT NULL CHECK (amount_minor > 0),
  refund_points bigint NOT NULL CHECK (refund_points >= 0),
  provider_refund_id varchar(255) UNIQUE,
  reason text,
  idempotency_key varchar(128) NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now(),
  completed_at timestamptz
);
