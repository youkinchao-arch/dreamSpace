ALTER TABLE image_pricing_config ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);

CREATE TABLE video_pricing_config (
  singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
  standard_per_second integer CHECK (standard_per_second BETWEEN 1 AND 1000000),
  promo_per_second integer CHECK (promo_per_second BETWEEN 1 AND 1000000),
  promo_starts_at timestamptz,
  promo_ends_at timestamptz,
  revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
  updated_by varchar(64),
  updated_at timestamptz,
  CHECK ((promo_per_second IS NULL AND promo_starts_at IS NULL AND promo_ends_at IS NULL)
      OR (standard_per_second IS NOT NULL AND promo_per_second IS NOT NULL AND promo_starts_at IS NOT NULL
          AND promo_ends_at IS NOT NULL AND promo_ends_at > promo_starts_at))
);
-- No fabricated default rate: the administrator must choose the video price.
INSERT INTO video_pricing_config(singleton) VALUES (true);

CREATE TABLE pricing_configuration_audits (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  media_type varchar(16) NOT NULL CHECK (media_type IN ('image','video')),
  changed_by varchar(64) NOT NULL,
  before_state jsonb NOT NULL,
  after_state jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
