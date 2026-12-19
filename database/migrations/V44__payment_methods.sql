ALTER TABLE system_payment_settings
  ADD COLUMN IF NOT EXISTS wechat_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS alipay_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS unionpay_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS visa_enabled boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS mastercard_enabled boolean NOT NULL DEFAULT false;

ALTER TABLE payment_orders
  ADD COLUMN IF NOT EXISTS payment_method varchar(24) NOT NULL DEFAULT 'visa'
    CHECK (payment_method IN ('wechat','alipay','unionpay','visa','mastercard'));
