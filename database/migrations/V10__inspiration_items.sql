-- Content published from reviewed generation assets. No new admin menu is needed;
-- it is managed inside the existing Content & Generation module.
CREATE TABLE IF NOT EXISTS inspiration_items (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 asset_id uuid NOT NULL UNIQUE REFERENCES generation_assets(id),
 title varchar(200) NOT NULL,
 public_prompt text NOT NULL,
 category varchar(64) NOT NULL DEFAULT '推荐',
 authorization_status varchar(16) NOT NULL DEFAULT 'internal'
   CHECK (authorization_status IN ('internal','authorized')),
 review_status varchar(16) NOT NULL DEFAULT 'approved'
   CHECK (review_status IN ('pending','approved','rejected')),
 publish_status varchar(16) NOT NULL DEFAULT 'published'
   CHECK (publish_status IN ('draft','published','off_shelf')),
 sort_order integer NOT NULL DEFAULT 0,
 published_by uuid REFERENCES admin_users(id),
 published_at timestamptz,
 created_at timestamptz NOT NULL DEFAULT now(),
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS inspiration_items_feed_idx
 ON inspiration_items(publish_status, category, sort_order DESC, published_at DESC);
