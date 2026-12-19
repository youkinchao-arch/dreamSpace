ALTER TABLE generation_tasks
  ADD COLUMN image_cost_points integer NOT NULL DEFAULT 1 CHECK (image_cost_points > 0);

ALTER TABLE credit_grants
  ALTER COLUMN subscription_id DROP NOT NULL,
  ADD COLUMN source varchar(24) NOT NULL DEFAULT 'subscription'
    CHECK (source IN ('subscription', 'admin_recharge')),
  ADD COLUMN source_transaction_id uuid REFERENCES credit_transactions(id);

ALTER TABLE credit_transactions
  DROP CONSTRAINT credit_transactions_type_check,
  ADD CONSTRAINT credit_transactions_type_check
    CHECK (type IN ('reserve','charge','release','refund','adjustment','recharge')),
  ADD COLUMN note varchar(500),
  ADD COLUMN created_by varchar(64);

CREATE TABLE image_pricing_config (
  singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
  standard_2k_points integer NOT NULL CHECK (standard_2k_points > 0),
  standard_4k_points integer NOT NULL CHECK (standard_4k_points > 0),
  promo_2k_points integer CHECK (promo_2k_points > 0),
  promo_4k_points integer CHECK (promo_4k_points > 0),
  promo_starts_at timestamptz,
  promo_ends_at timestamptz,
  updated_by varchar(64),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK ((promo_starts_at IS NULL AND promo_ends_at IS NULL)
      OR (promo_starts_at IS NOT NULL AND promo_ends_at IS NOT NULL AND promo_ends_at > promo_starts_at))
);

INSERT INTO image_pricing_config(singleton, standard_2k_points, standard_4k_points)
VALUES (true, 10, 20)
ON CONFLICT (singleton) DO NOTHING;

INSERT INTO permissions(code,name) VALUES
  ('operations.read','查看业务运营'),('operations.write','维护业务运营')
ON CONFLICT(code) DO NOTHING;
INSERT INTO role_permissions(role_id,permission_id)
SELECT r.id,p.id FROM roles r CROSS JOIN permissions p
WHERE r.code='SUPER_ADMIN' AND p.code IN ('operations.read','operations.write')
ON CONFLICT DO NOTHING;
