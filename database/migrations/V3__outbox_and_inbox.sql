CREATE TABLE outbox_events (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), aggregate_type varchar(64) NOT NULL,
 aggregate_id uuid NOT NULL, event_type varchar(128) NOT NULL, payload jsonb NOT NULL,
 occurred_at timestamptz NOT NULL DEFAULT now(), published_at timestamptz, publish_attempts integer NOT NULL DEFAULT 0 CHECK (publish_attempts >= 0),
 last_error text, CONSTRAINT outbox_event_identity_uq UNIQUE (aggregate_type, aggregate_id, event_type, occurred_at)
);
CREATE INDEX outbox_unpublished_idx ON outbox_events(occurred_at, id) WHERE published_at IS NULL;
CREATE TABLE inbox_events (
 consumer_name varchar(128) NOT NULL, event_id uuid NOT NULL, received_at timestamptz NOT NULL DEFAULT now(),
 processed_at timestamptz, last_error text, PRIMARY KEY (consumer_name, event_id)
);
