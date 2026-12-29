-- Rewards are separate from purchases. No subscription, receipt or refund entitlement is created.
CREATE TABLE system_reward_settings (
  singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
  checkin_points integer NOT NULL DEFAULT 20 CHECK (checkin_points BETWEEN 0 AND 100000),
  invite_points integer NOT NULL DEFAULT 50 CHECK (invite_points BETWEEN 0 AND 100000),
  revision bigint NOT NULL DEFAULT 1 CHECK (revision > 0),
  updated_by varchar(64),
  updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO system_reward_settings DEFAULT VALUES;

CREATE TABLE reward_setting_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  revision bigint NOT NULL UNIQUE,
  changed_by varchar(64) NOT NULL,
  before_checkin integer NOT NULL,
  after_checkin integer NOT NULL,
  before_invite integer NOT NULL,
  after_invite integer NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE invitation_codes (
  user_id uuid PRIMARY KEY REFERENCES users(id),
  code varchar(12) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9]{12}$'),
  created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE credit_grants DROP CONSTRAINT credit_grants_source_check;
ALTER TABLE credit_grants ADD CONSTRAINT credit_grants_source_check
  CHECK (source IN ('subscription','admin_recharge','refund','reward'));
ALTER TABLE credit_grants ADD CONSTRAINT reward_grant_check
  CHECK (source <> 'reward' OR (subscription_id IS NULL AND source_transaction_id IS NOT NULL
    AND refund_held_points = 0 AND refunded_points = 0));
CREATE UNIQUE INDEX reward_grant_transaction_uq ON credit_grants(source_transaction_id) WHERE source='reward';

ALTER TABLE credit_transactions DROP CONSTRAINT credit_transactions_type_check;
ALTER TABLE credit_transactions ADD CONSTRAINT credit_transactions_type_check
  CHECK (type IN ('reserve','charge','release','refund','adjustment','recharge','refund_hold',
    'refund_release','payment_refund','daily_checkin','invite_reward'));

-- One immutable event per qualifying action. A paused invitation has attribution only.
CREATE TABLE credit_rewards (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid NOT NULL REFERENCES users(id),
  kind varchar(16) NOT NULL CHECK (kind IN ('daily_checkin','invite_reward')),
  business_date date NOT NULL,
  invited_user_id uuid UNIQUE REFERENCES users(id),
  settings_revision bigint NOT NULL CHECK (settings_revision > 0),
  points integer NOT NULL CHECK (points BETWEEN 0 AND 100000),
  transaction_id uuid UNIQUE REFERENCES credit_transactions(id),
  grant_id uuid UNIQUE REFERENCES credit_grants(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL DEFAULT TIMESTAMPTZ '2099-12-31 23:59:59+08',
  CHECK ((kind='daily_checkin' AND invited_user_id IS NULL AND points>0)
      OR (kind='invite_reward' AND invited_user_id IS NOT NULL AND invited_user_id<>user_id)),
  CHECK ((points=0 AND transaction_id IS NULL AND grant_id IS NULL)
      OR (points>0 AND transaction_id IS NOT NULL AND grant_id IS NOT NULL)),
  CHECK (business_date=(created_at AT TIME ZONE 'Asia/Shanghai')::date)
);
CREATE UNIQUE INDEX credit_rewards_daily_uq ON credit_rewards(user_id,business_date) WHERE kind='daily_checkin';
CREATE INDEX credit_rewards_user_time_idx ON credit_rewards(user_id,created_at DESC);
