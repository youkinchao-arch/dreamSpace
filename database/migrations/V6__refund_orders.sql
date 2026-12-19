CREATE TABLE refund_orders (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 external_order_no varchar(128) NOT NULL UNIQUE,
 code_id uuid REFERENCES redemption_codes(id),
 user_id uuid NOT NULL REFERENCES users(id),
 refund_points bigint NOT NULL CHECK (refund_points >= 0),
 status varchar(16) NOT NULL DEFAULT 'requested' CHECK (status IN ('requested','completed','rejected')),
 reason text,
 idempotency_key varchar(128) NOT NULL UNIQUE,
 created_at timestamptz NOT NULL DEFAULT now(),
 completed_at timestamptz,
 expires_at timestamptz NOT NULL DEFAULT TIMESTAMPTZ '2099-12-31 23:59:59+08',
 CONSTRAINT refund_order_deadline_ck CHECK (expires_at = TIMESTAMPTZ '2099-12-31 23:59:59+08')
);
CREATE INDEX refund_orders_user_created_idx ON refund_orders(user_id,created_at DESC);
