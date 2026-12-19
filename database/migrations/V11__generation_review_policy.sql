CREATE TABLE generation_review_policy (
    id smallint PRIMARY KEY CHECK (id = 1),
    review_required boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO generation_review_policy (id, review_required) VALUES (1, false);
