-- Optional operational evidence. Applications remain compatible before this migration is applied.
CREATE TABLE IF NOT EXISTS operations_instance_metric_samples (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  instance_id varchar(128) NOT NULL,
  observed_at timestamptz NOT NULL,
  uptime_ms bigint,
  heap_used_bytes bigint,
  heap_committed_bytes bigint,
  heap_max_bytes bigint,
  non_heap_used_bytes bigint,
  non_heap_committed_bytes bigint,
  thread_count integer,
  daemon_thread_count integer,
  gc_collection_count bigint,
  gc_collection_time_ms bigint,
  loaded_class_count integer,
  process_cpu_load numeric,
  system_cpu_load numeric,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT operations_instance_metric_sample_uq UNIQUE (instance_id, observed_at)
);
CREATE INDEX IF NOT EXISTS operations_instance_metric_samples_time_idx
  ON operations_instance_metric_samples (observed_at DESC, instance_id);
