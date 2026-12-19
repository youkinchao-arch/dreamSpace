-- Social relations are private to the acting user and never carry storage keys.
CREATE TABLE inspiration_likes (
  user_id uuid NOT NULL REFERENCES users(id),
  inspiration_id uuid NOT NULL REFERENCES inspiration_items(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, inspiration_id)
);
CREATE INDEX inspiration_likes_inspiration_idx ON inspiration_likes(inspiration_id, created_at DESC);

CREATE TABLE inspiration_favorites (
  user_id uuid NOT NULL REFERENCES users(id),
  inspiration_id uuid NOT NULL REFERENCES inspiration_items(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, inspiration_id)
);
CREATE INDEX inspiration_favorites_inspiration_idx ON inspiration_favorites(inspiration_id, created_at DESC);

CREATE TABLE author_follows (
  follower_id uuid NOT NULL REFERENCES users(id),
  author_id uuid NOT NULL REFERENCES users(id),
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (follower_id, author_id),
  CHECK (follower_id <> author_id)
);
CREATE INDEX author_follows_author_idx ON author_follows(author_id, created_at DESC);
