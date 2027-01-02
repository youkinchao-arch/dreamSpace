# PostgreSQL 字段和外键索引

以下结构来自 PostgreSQL 17 空库执行 67 个活动迁移（最高 V70）后的 public 模式。共 104 张业务与运维表、908 个字段、118 条外键。另有兼容视图 `generation_reference_bindings`，不计入表和字段数。未采集行数据。非空指数据库 NOT NULL 标记，写入时还应核对默认值、索引和检查约束。安装器自己的 `dreamspace_deployment` 与 `dreamspace_schema_history` 不列入下方业务表清单。

[业务含义](data-dictionary.md) · [索引和约束原文](../../database/migrations)

<details><summary>admin_operation_audits · 7 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `employee_no` | character varying(64) | 是 |
| `http_method` | character varying(16) | 是 |
| `path` | character varying(512) | 是 |
| `status` | integer | 是 |
| `request_id` | character varying(128) | 否 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>admin_user_roles · 2 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `admin_user_id` | uuid | 是 |
| `role_id` | uuid | 是 |

- `FOREIGN KEY (admin_user_id) REFERENCES admin_users(id)`
- `FOREIGN KEY (role_id) REFERENCES roles(id)`

</details>

<details><summary>admin_users · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `employee_no` | character varying(64) | 是 |
| `display_name` | character varying(128) | 是 |
| `password_hash` | text | 是 |
| `email` | character varying(320) | 否 |
| `status` | character varying(16) | 是 |
| `last_login_at` | timestamp with time zone | 否 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>agreement_acceptances · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `agreement_version` | character varying(64) | 是 |
| `accepted_at` | timestamp with time zone | 是 |
| `ip` | inet | 否 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>ai_tag_model_config · 12 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | smallint | 是 |
| `provider_code` | character varying(64) | 是 |
| `provider_name` | character varying(128) | 是 |
| `provider_model_id` | character varying(128) | 是 |
| `protocol` | character varying(32) | 是 |
| `base_url` | text | 是 |
| `encrypted_api_key` | text | 否 |
| `timeout_ms` | integer | 是 |
| `max_retries` | integer | 是 |
| `version` | bigint | 是 |
| `updated_by` | character varying(128) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>ai_tag_model_configs · 16 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `display_name` | character varying(128) | 是 |
| `model_code` | character varying(64) | 是 |
| `provider_code` | character varying(64) | 是 |
| `provider_name` | character varying(128) | 是 |
| `provider_model_id` | character varying(128) | 是 |
| `protocol` | character varying(32) | 是 |
| `base_url` | text | 是 |
| `encrypted_api_key` | text | 否 |
| `timeout_ms` | integer | 是 |
| `max_retries` | integer | 是 |
| `status` | character varying(16) | 是 |
| `version` | bigint | 是 |
| `created_at` | timestamp with time zone | 是 |
| `updated_by` | character varying(128) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>ai_tag_model_configs_audits · 7 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `model_id` | uuid | 否 |
| `model_code` | character varying(64) | 是 |
| `changed_by` | character varying(128) | 否 |
| `before_state` | jsonb | 否 |
| `after_state` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (model_id) REFERENCES ai_tag_model_configs(id) ON DELETE SET NULL`

</details>

<details><summary>ai_tag_model_configuration_audits · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `changed_by` | character varying(128) | 否 |
| `before_state` | jsonb | 否 |
| `after_state` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>announcements · 11 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `title` | character varying(200) | 是 |
| `content` | text | 是 |
| `level` | character varying(16) | 是 |
| `status` | character varying(16) | 是 |
| `starts_at` | timestamp with time zone | 是 |
| `ends_at` | timestamp with time zone | 否 |
| `created_by` | character varying(120) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `published_at` | timestamp with time zone | 否 |

</details>

<details><summary>author_follows · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `follower_id` | uuid | 是 |
| `author_id` | uuid | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (author_id) REFERENCES users(id)`
- `FOREIGN KEY (follower_id) REFERENCES users(id)`

</details>

<details><summary>catalog_upgrade_v69 · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `draft_id` | uuid | 是 |
| `source_version` | integer | 是 |
| `template` | character varying(16) | 是 |
| `completed_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (draft_id) REFERENCES model_drafts(id)`

</details>

<details><summary>credential_rotation_audits · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `employee_no` | character varying(64) | 是 |
| `updated_count` | integer | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>credit_accounts · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `user_id` | uuid | 是 |
| `available_points` | bigint | 是 |
| `frozen_points` | bigint | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `refund_held_points` | bigint | 是 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>credit_allocations · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `transaction_id` | uuid | 是 |
| `grant_id` | uuid | 是 |
| `points` | bigint | 是 |

- `FOREIGN KEY (grant_id) REFERENCES credit_grants(id)`
- `FOREIGN KEY (transaction_id) REFERENCES credit_transactions(id)`

</details>

<details><summary>credit_grants · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `subscription_id` | uuid | 否 |
| `user_id` | uuid | 是 |
| `granted_points` | bigint | 是 |
| `consumed_points` | bigint | 是 |
| `created_at` | timestamp with time zone | 是 |
| `source` | character varying(24) | 是 |
| `source_transaction_id` | uuid | 否 |
| `refund_held_points` | bigint | 是 |
| `refunded_points` | bigint | 是 |

- `FOREIGN KEY (source_transaction_id) REFERENCES credit_transactions(id)`
- `FOREIGN KEY (subscription_id) REFERENCES subscriptions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>credit_rewards · 11 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `kind` | character varying(16) | 是 |
| `business_date` | date | 是 |
| `invited_user_id` | uuid | 否 |
| `settings_revision` | bigint | 是 |
| `points` | integer | 是 |
| `transaction_id` | uuid | 否 |
| `grant_id` | uuid | 否 |
| `created_at` | timestamp with time zone | 是 |
| `expires_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (grant_id) REFERENCES credit_grants(id)`
- `FOREIGN KEY (invited_user_id) REFERENCES users(id)`
- `FOREIGN KEY (transaction_id) REFERENCES credit_transactions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>credit_transactions · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `task_id` | uuid | 否 |
| `type` | character varying(16) | 是 |
| `points` | bigint | 是 |
| `idempotency_key` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `note` | character varying(500) | 否 |
| `created_by` | character varying(64) | 否 |

- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>generation_assets · 23 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `task_id` | uuid | 是 |
| `asset_index` | integer | 是 |
| `object_key` | text | 是 |
| `review_status` | character varying(16) | 是 |
| `reviewed_at` | timestamp with time zone | 否 |
| `expires_at` | timestamp with time zone | 是 |
| `created_at` | timestamp with time zone | 是 |
| `cleanup_requested_at` | timestamp with time zone | 否 |
| `storage_deleted_at` | timestamp with time zone | 否 |
| `cleanup_attempts` | integer | 是 |
| `cleanup_next_attempt_at` | timestamp with time zone | 否 |
| `cleanup_last_error` | character varying(256) | 否 |
| `content_type` | character varying(32) | 否 |
| `pixel_width` | integer | 否 |
| `pixel_height` | integer | 否 |
| `byte_size` | bigint | 否 |
| `media_type` | text | 是 |
| `cover_key` | text | 否 |
| `cover_size` | bigint | 否 |
| `duration_ms` | integer | 否 |
| `video_codec` | text | 否 |
| `audio_codec` | text | 否 |

- `FOREIGN KEY (task_id, media_type) REFERENCES generation_tasks(id, media_type)`
- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`

</details>

<details><summary>generation_image_receipts · 15 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `attempt_no` | integer | 是 |
| `encrypted_result` | text | 否 |
| `state` | character varying(16) | 是 |
| `failure_code` | character varying(40) | 否 |
| `auto_tries` | smallint | 是 |
| `manual_tries` | smallint | 是 |
| `revision` | integer | 是 |
| `retry_at` | timestamp with time zone | 是 |
| `lease` | uuid | 否 |
| `lease_until` | timestamp with time zone | 否 |
| `requested_by` | character varying(128) | 否 |
| `requested_at` | timestamp with time zone | 否 |
| `received_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (task_id, attempt_no) REFERENCES task_attempts(task_id, attempt_no)`

</details>

<details><summary>generation_image_units · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `unit_index` | smallint | 是 |
| `state` | character varying(16) | 是 |
| `lease` | uuid | 否 |
| `attempt_no` | integer | 否 |
| `object_key` | text | 否 |
| `object_digest` | character(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (task_id, attempt_no) REFERENCES task_attempts(task_id, attempt_no)`
- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`

</details>

<details><summary>generation_privacy_audits · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `task_id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `is_private` | boolean | 是 |
| `removed_inspirations` | integer | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>generation_reconciliations · 11 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `started_at` | timestamp with time zone | 是 |
| `deadline_at` | timestamp with time zone | 否 |
| `invalid_html` | boolean | 是 |
| `next_check_at` | timestamp with time zone | 否 |
| `issue` | character varying(32) | 否 |
| `resolution` | character varying(32) | 否 |
| `resolved_at` | timestamp with time zone | 否 |
| `operator_no` | character varying(128) | 否 |
| `reason` | character varying(300) | 否 |
| `released_points` | bigint | 否 |

- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`

</details>

<details><summary>generation_reference_uploads · 16 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `reference_key` | character varying(64) | 是 |
| `user_id` | uuid | 是 |
| `object_key` | text | 是 |
| `content_type` | character varying(32) | 是 |
| `pixel_width` | integer | 是 |
| `pixel_height` | integer | 是 |
| `byte_size` | bigint | 是 |
| `sha256` | character(64) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `expires_at` | timestamp with time zone | 否 |
| `deleted_at` | timestamp with time zone | 否 |
| `cleanup_attempts` | integer | 是 |
| `cleanup_next_attempt_at` | timestamp with time zone | 否 |
| `cleanup_last_error` | character varying(256) | 否 |
| `display_swap` | boolean | 否 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>generation_review_policy · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | smallint | 是 |
| `review_required` | boolean | 是 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>generation_sessions · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `created_at` | timestamp with time zone | 是 |
| `title` | character varying(80) | 是 |
| `deleted_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>generation_tag_analyses · 13 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `settings_version` | bigint | 是 |
| `model_id` | uuid | 否 |
| `model_version` | bigint | 否 |
| `status` | character varying(16) | 是 |
| `attempts` | smallint | 是 |
| `claim_token` | uuid | 否 |
| `due_at` | timestamp with time zone | 是 |
| `tags` | text[] | 是 |
| `failure_code` | character varying(32) | 否 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `title` | character varying(15) | 否 |

- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id) ON DELETE CASCADE`

</details>

<details><summary>generation_task_lifecycle_events · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `task_id` | uuid | 是 |
| `from_status` | character varying(32) | 否 |
| `to_status` | character varying(32) | 是 |
| `occurred_at` | timestamp with time zone | 是 |
| `source` | character varying(64) | 是 |

</details>

<details><summary>generation_task_references · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `position` | smallint | 是 |
| `reference_count` | smallint | 是 |
| `upload_id` | uuid | 是 |

- `FOREIGN KEY (task_id, user_id, reference_count) REFERENCES generation_tasks(id, user_id, reference_count)`
- `FOREIGN KEY (upload_id, user_id) REFERENCES generation_reference_uploads(id, user_id)`

</details>

<details><summary>generation_task_tags · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `tag_id` | uuid | 是 |
| `position` | smallint | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (tag_id) REFERENCES inspiration_tags(id)`
- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`

</details>

<details><summary>generation_tasks · 39 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `session_id` | uuid | 否 |
| `user_id` | uuid | 是 |
| `idempotency_key` | character varying(128) | 是 |
| `prompt` | text | 是 |
| `aspect_ratio` | character varying(16) | 是 |
| `resolution` | character varying(16) | 是 |
| `image_count` | integer | 否 |
| `status` | character varying(24) | 是 |
| `reserved_points` | bigint | 是 |
| `charged_points` | bigint | 是 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `reference_object_key` | text | 否 |
| `claim_token` | uuid | 否 |
| `claimed_at` | timestamp with time zone | 否 |
| `deleted_at` | timestamp with time zone | 否 |
| `failure_reason` | text | 否 |
| `image_cost_points` | integer | 否 |
| `pending_failover_endpoint_id` | uuid | 否 |
| `is_private` | boolean | 是 |
| `storage_cleanup_requested_at` | timestamp with time zone | 否 |
| `image_parameters` | jsonb | 否 |
| `request_fingerprint` | character(64) | 否 |
| `image_publication_id` | uuid | 否 |
| `image_publication_version` | integer | 否 |
| `image_model_name` | character varying(128) | 否 |
| `image_quote_id` | uuid | 否 |
| `image_pricing_snapshot` | jsonb | 否 |
| `reference_count` | smallint | 否 |
| `per_image` | boolean | 是 |
| `media_type` | text | 是 |
| `video_publication_id` | uuid | 否 |
| `video_publication_version` | integer | 否 |
| `video_quote_id` | uuid | 否 |
| `video_model_name` | character varying(128) | 否 |
| `video_parameters` | jsonb | 否 |
| `clip_count` | smallint | 否 |
| `duration_seconds` | smallint | 否 |

- `FOREIGN KEY (image_publication_id, image_publication_version) REFERENCES image_publication_versions(publication_id, version) MATCH FULL`
- `FOREIGN KEY (session_id) REFERENCES generation_sessions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`
- `FOREIGN KEY (video_publication_id, video_publication_version) REFERENCES video_publication_versions(publication_id, version) MATCH FULL`

</details>

<details><summary>image_catalog · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `singleton` | boolean | 是 |
| `revision` | bigint | 是 |
| `default_id` | uuid | 否 |
| `legacy_id` | uuid | 否 |

- `FOREIGN KEY (default_id) REFERENCES image_publications(id)`
- `FOREIGN KEY (legacy_id) REFERENCES image_publications(id)`

</details>

<details><summary>image_pricing_config · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `singleton` | boolean | 是 |
| `standard_2k_points` | integer | 是 |
| `standard_4k_points` | integer | 是 |
| `promo_2k_points` | integer | 否 |
| `promo_4k_points` | integer | 否 |
| `promo_starts_at` | timestamp with time zone | 否 |
| `promo_ends_at` | timestamp with time zone | 否 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |
| `revision` | bigint | 是 |

</details>

<details><summary>image_publication_audits · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `publication_id` | uuid | 是 |
| `actor` | character varying(128) | 是 |
| `request_id` | uuid | 是 |
| `operation` | character varying(24) | 是 |
| `request_digest` | character(64) | 是 |
| `before_state` | jsonb | 是 |
| `after_state` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (publication_id) REFERENCES image_publications(id)`

</details>

<details><summary>image_publication_nodes · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `publication_id` | uuid | 是 |
| `version` | integer | 是 |
| `endpoint_id` | uuid | 是 |
| `role` | character varying(16) | 是 |
| `protocol` | character varying(32) | 是 |
| `base_url` | text | 是 |
| `credential_id` | uuid | 是 |
| `timeout_ms` | integer | 是 |
| `max_retries` | integer | 是 |

- `FOREIGN KEY (credential_id) REFERENCES provider_credentials(id)`
- `FOREIGN KEY (endpoint_id) REFERENCES model_endpoints(id)`
- `FOREIGN KEY (publication_id, version) REFERENCES image_publication_versions(publication_id, version)`

</details>

<details><summary>image_publication_versions · 13 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `publication_id` | uuid | 是 |
| `version` | integer | 是 |
| `draft_id` | uuid | 否 |
| `draft_version` | integer | 否 |
| `display_name` | character varying(128) | 是 |
| `adapter` | character varying(32) | 是 |
| `provider_code` | character varying(64) | 是 |
| `provider_model_id` | character varying(128) | 是 |
| `reference_image` | boolean | 是 |
| `sort_order` | integer | 是 |
| `created_at` | timestamp with time zone | 是 |
| `published_by` | character varying(128) | 是 |
| `custom_template` | character varying(16) | 否 |

- `FOREIGN KEY (draft_id, draft_version) REFERENCES model_draft_versions(draft_id, version) MATCH FULL`
- `FOREIGN KEY (publication_id) REFERENCES image_publications(id)`

</details>

<details><summary>image_publications · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `model_id` | uuid | 是 |
| `draft_id` | uuid | 否 |
| `current_version` | integer | 是 |
| `sale_revision` | bigint | 是 |
| `enabled` | boolean | 是 |

- `FOREIGN KEY (draft_id) REFERENCES model_drafts(id)`
- `FOREIGN KEY (id, current_version) REFERENCES image_publication_versions(publication_id, version) DEFERRABLE INITIALLY DEFERRED`
- `FOREIGN KEY (model_id) REFERENCES models(id)`

</details>

<details><summary>inbox_events · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `consumer_name` | character varying(128) | 是 |
| `event_id` | uuid | 是 |
| `received_at` | timestamp with time zone | 是 |
| `processed_at` | timestamp with time zone | 否 |
| `last_error` | text | 否 |

</details>

<details><summary>inspiration_favorites · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `user_id` | uuid | 是 |
| `inspiration_id` | uuid | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (inspiration_id) REFERENCES inspiration_items(id) ON DELETE CASCADE`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>inspiration_items · 16 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `asset_id` | uuid | 是 |
| `title` | character varying(200) | 是 |
| `public_prompt` | text | 是 |
| `category` | character varying(64) | 是 |
| `authorization_status` | character varying(16) | 是 |
| `review_status` | character varying(16) | 是 |
| `publish_status` | character varying(16) | 是 |
| `sort_order` | integer | 是 |
| `published_by` | uuid | 否 |
| `published_at` | timestamp with time zone | 否 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `aspect_ratio` | character varying(16) | 否 |
| `resolution` | character varying(16) | 否 |
| `image_count` | integer | 否 |

- `FOREIGN KEY (asset_id) REFERENCES generation_assets(id)`
- `FOREIGN KEY (published_by) REFERENCES admin_users(id)`

</details>

<details><summary>inspiration_likes · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `user_id` | uuid | 是 |
| `inspiration_id` | uuid | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (inspiration_id) REFERENCES inspiration_items(id) ON DELETE CASCADE`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>inspiration_tag_aliases · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `tag_id` | uuid | 是 |
| `alias` | character varying(64) | 是 |
| `normalized_alias` | character varying(64) | 是 |

- `FOREIGN KEY (tag_id) REFERENCES inspiration_tags(id)`

</details>

<details><summary>inspiration_tags · 7 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `slug` | character varying(64) | 是 |
| `name` | character varying(64) | 是 |
| `status` | character varying(16) | 是 |
| `source` | character varying(16) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>invitation_codes · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `user_id` | uuid | 是 |
| `code` | character varying(12) | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>model_archives · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `model_id` | uuid | 是 |
| `actor` | character varying(128) | 是 |
| `reason` | character varying(240) | 是 |
| `archived_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (model_id) REFERENCES models(id)`

</details>

<details><summary>model_configuration_audits · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `model_code` | character varying(64) | 是 |
| `changed_by` | character varying(64) | 否 |
| `before_state` | jsonb | 否 |
| `after_state` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |
| `request_id` | uuid | 否 |
| `request_digest` | character(64) | 否 |
| `mutation_receipt` | jsonb | 否 |

</details>

<details><summary>model_draft_credentials · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `draft_id` | uuid | 是 |
| `role` | character varying(7) | 是 |
| `encrypted_secret` | text | 是 |

- `FOREIGN KEY (draft_id) REFERENCES model_drafts(id)`

</details>

<details><summary>model_draft_preset_history · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `draft_id` | uuid | 是 |
| `version` | integer | 是 |
| `preset_code` | character varying(16) | 是 |
| `preset_version` | integer | 是 |

- `FOREIGN KEY (draft_id, version) REFERENCES model_draft_versions(draft_id, version)`
- `FOREIGN KEY (preset_code, preset_version) REFERENCES model_presets(code, version)`

</details>

<details><summary>model_draft_prices · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `draft_id` | uuid | 是 |
| `version` | integer | 是 |
| `spec` | character varying(512) | 是 |
| `unit` | character varying(8) | 是 |
| `points` | integer | 是 |
| `promo` | integer | 否 |

- `FOREIGN KEY (draft_id, version) REFERENCES model_draft_versions(draft_id, version)`

</details>

<details><summary>model_draft_versions · 16 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `draft_id` | uuid | 是 |
| `version` | integer | 是 |
| `configuration` | jsonb | 是 |
| `dimensions` | text[] | 是 |
| `price_count` | integer | 是 |
| `missing_count` | integer | 是 |
| `missing_config` | text[] | 是 |
| `promo_start` | timestamp with time zone | 否 |
| `promo_end` | timestamp with time zone | 否 |
| `changed_by` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `changes` | text[] | 是 |
| `request_id` | uuid | 是 |
| `request_digest` | character(64) | 是 |
| `price_approved_by` | character varying(128) | 否 |
| `price_scope_digest` | character(64) | 否 |

- `FOREIGN KEY (draft_id) REFERENCES model_drafts(id)`

</details>

<details><summary>model_drafts · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `preset_code` | character varying(16) | 是 |
| `preset_version` | integer | 是 |
| `version` | integer | 是 |
| `updated_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (preset_code, preset_version) REFERENCES model_presets(code, version)`

</details>

<details><summary>model_endpoints · 14 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `model_id` | uuid | 是 |
| `credential_id` | uuid | 否 |
| `role` | character varying(16) | 是 |
| `node_name` | character varying(128) | 是 |
| `protocol` | character varying(32) | 是 |
| `base_url` | text | 是 |
| `timeout_ms` | integer | 是 |
| `max_retries` | integer | 是 |
| `health_status` | character varying(16) | 是 |
| `last_checked_at` | timestamp with time zone | 否 |
| `last_failure_reason` | text | 否 |
| `enabled` | boolean | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (credential_id) REFERENCES provider_credentials(id)`
- `FOREIGN KEY (model_id) REFERENCES models(id)`

</details>

<details><summary>model_preset_audits · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `actor` | character varying(128) | 是 |
| `request_id` | uuid | 是 |
| `request_digest` | character(64) | 是 |
| `operation` | text | 是 |
| `code` | character varying(16) | 是 |
| `version` | integer | 是 |
| `revision` | integer | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (code, version) REFERENCES model_presets(code, version)`

</details>

<details><summary>model_preset_heads · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `code` | character varying(16) | 是 |
| `current_version` | integer | 是 |
| `revision` | integer | 是 |
| `archived` | boolean | 是 |

- `FOREIGN KEY (code, current_version) REFERENCES model_presets(code, version)`

</details>

<details><summary>model_presets · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `code` | character varying(16) | 是 |
| `version` | integer | 是 |
| `media` | character varying(8) | 是 |
| `source_name` | character varying(128) | 是 |
| `definition` | jsonb | 是 |
| `binding` | jsonb | 否 |

</details>

<details><summary>model_providers · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `code` | character varying(64) | 是 |
| `name` | character varying(128) | 是 |
| `protocol` | character varying(32) | 是 |
| `status` | character varying(16) | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>model_transfer_audits · 7 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `actor` | character varying(64) | 是 |
| `operation` | text | 是 |
| `request_id` | uuid | 是 |
| `file_digest` | text | 否 |
| `summary` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>model_transfer_previews · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `actor` | character varying(128) | 是 |
| `file_digest` | text | 是 |
| `target_revision` | text | 是 |
| `expires_at` | timestamp with time zone | 是 |

</details>

<details><summary>models · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `provider_id` | uuid | 是 |
| `code` | character varying(64) | 是 |
| `display_name` | character varying(128) | 是 |
| `provider_model_id` | character varying(128) | 是 |
| `capabilities` | jsonb | 是 |
| `status` | character varying(16) | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (provider_id) REFERENCES model_providers(id)`

</details>

<details><summary>operations_alert_deliveries · 13 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `alert_id` | uuid | 是 |
| `dedupe_key` | character varying(320) | 是 |
| `channel` | character varying(32) | 是 |
| `payload` | jsonb | 是 |
| `status` | character varying(20) | 是 |
| `attempts` | integer | 是 |
| `next_attempt_at` | timestamp with time zone | 是 |
| `locked_at` | timestamp with time zone | 否 |
| `last_error` | character varying(1000) | 否 |
| `delivered_at` | timestamp with time zone | 否 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (alert_id) REFERENCES operations_alerts(id) ON DELETE CASCADE`

</details>

<details><summary>operations_alerts · 18 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `dedupe_key` | character varying(240) | 是 |
| `code` | character varying(80) | 是 |
| `severity` | character varying(16) | 是 |
| `title` | character varying(240) | 是 |
| `detail` | text | 是 |
| `status` | character varying(20) | 是 |
| `occurrence_count` | bigint | 是 |
| `first_seen_at` | timestamp with time zone | 是 |
| `last_seen_at` | timestamp with time zone | 是 |
| `acknowledged_at` | timestamp with time zone | 否 |
| `acknowledged_by` | character varying(120) | 否 |
| `resolved_at` | timestamp with time zone | 否 |
| `resolved_by` | character varying(120) | 否 |
| `metadata` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `notification_epoch` | bigint | 是 |

</details>

<details><summary>operations_instance_metric_samples · 17 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `instance_id` | character varying(128) | 是 |
| `observed_at` | timestamp with time zone | 是 |
| `uptime_ms` | bigint | 否 |
| `heap_used_bytes` | bigint | 否 |
| `heap_committed_bytes` | bigint | 否 |
| `heap_max_bytes` | bigint | 否 |
| `non_heap_used_bytes` | bigint | 否 |
| `non_heap_committed_bytes` | bigint | 否 |
| `thread_count` | integer | 否 |
| `daemon_thread_count` | integer | 否 |
| `gc_collection_count` | bigint | 否 |
| `gc_collection_time_ms` | bigint | 否 |
| `loaded_class_count` | integer | 否 |
| `process_cpu_load` | numeric | 否 |
| `system_cpu_load` | numeric | 否 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>operations_job_runs · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `service_name` | character varying(128) | 是 |
| `job_name` | character varying(128) | 是 |
| `instance_id` | character varying(128) | 是 |
| `started_at` | timestamp with time zone | 是 |
| `finished_at` | timestamp with time zone | 否 |
| `status` | character varying(16) | 是 |
| `duration_ms` | bigint | 否 |
| `error_summary` | character varying(500) | 否 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>outbox_events · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `aggregate_type` | character varying(64) | 是 |
| `aggregate_id` | uuid | 是 |
| `event_type` | character varying(128) | 是 |
| `payload` | jsonb | 是 |
| `occurred_at` | timestamp with time zone | 是 |
| `published_at` | timestamp with time zone | 否 |
| `publish_attempts` | integer | 是 |
| `last_error` | text | 否 |

</details>

<details><summary>payment_events · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `provider` | character varying(16) | 是 |
| `event_id` | character varying(255) | 是 |
| `order_id` | uuid | 否 |
| `event_type` | character varying(128) | 是 |
| `payload` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |
| `processed_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (order_id) REFERENCES payment_orders(id)`

</details>

<details><summary>payment_orders · 28 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `plan_version_id` | uuid | 是 |
| `provider` | character varying(16) | 是 |
| `currency` | character varying(3) | 是 |
| `amount_minor` | bigint | 是 |
| `granted_points` | bigint | 是 |
| `status` | character varying(24) | 是 |
| `provider_order_id` | character varying(255) | 否 |
| `idempotency_key` | character varying(128) | 是 |
| `credit_transaction_id` | uuid | 否 |
| `checkout_url` | character varying(2000) | 否 |
| `failure_reason` | text | 否 |
| `created_at` | timestamp with time zone | 是 |
| `paid_at` | timestamp with time zone | 否 |
| `credited_at` | timestamp with time zone | 否 |
| `updated_at` | timestamp with time zone | 是 |
| `payment_method` | character varying(128) | 是 |
| `gateway_snapshot` | jsonb | 是 |
| `test_mode` | boolean | 是 |
| `checkout_lease` | uuid | 否 |
| `checkout_started_at` | timestamp with time zone | 否 |
| `checkout_attempts` | integer | 是 |
| `settled_reference` | character varying(255) | 否 |
| `checkout_uncertain` | boolean | 是 |
| `checkout_action` | jsonb | 否 |
| `next_query_at` | timestamp with time zone | 否 |
| `query_lease_until` | timestamp with time zone | 否 |

- `FOREIGN KEY (credit_transaction_id) REFERENCES credit_transactions(id)`
- `FOREIGN KEY (plan_version_id) REFERENCES plan_versions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>payment_refunds · 14 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `payment_order_id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `status` | character varying(24) | 是 |
| `amount_minor` | bigint | 是 |
| `refund_points` | bigint | 是 |
| `provider_refund_id` | character varying(255) | 否 |
| `reason` | text | 否 |
| `idempotency_key` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `completed_at` | timestamp with time zone | 否 |
| `grant_id` | uuid | 否 |
| `hold_transaction_id` | uuid | 否 |
| `settlement_transaction_id` | uuid | 否 |

- `FOREIGN KEY (grant_id) REFERENCES credit_grants(id)`
- `FOREIGN KEY (hold_transaction_id) REFERENCES credit_transactions(id)`
- `FOREIGN KEY (payment_order_id) REFERENCES payment_orders(id)`
- `FOREIGN KEY (settlement_transaction_id) REFERENCES credit_transactions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>paypal_payment_operations · 13 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `order_id` | uuid | 是 |
| `create_request_id` | uuid | 是 |
| `capture_request_id` | uuid | 是 |
| `create_first_at` | timestamp with time zone | 否 |
| `capture_first_at` | timestamp with time zone | 否 |
| `lease` | uuid | 否 |
| `lease_started_at` | timestamp with time zone | 否 |
| `approved` | boolean | 是 |
| `state` | character varying(32) | 是 |
| `next_attempt_at` | timestamp with time zone | 否 |
| `attempts` | integer | 是 |
| `last_error` | character varying(128) | 否 |
| `updated_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (order_id) REFERENCES payment_orders(id)`

</details>

<details><summary>permissions · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `code` | character varying(128) | 是 |
| `name` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>plan_versions · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `plan_id` | uuid | 是 |
| `version` | integer | 是 |
| `price_cents` | integer | 是 |
| `grant_points` | integer | 是 |
| `expires_at` | timestamp with time zone | 是 |
| `status` | character varying(16) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `published_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (plan_id) REFERENCES plans(id)`

</details>

<details><summary>plans · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `code` | character varying(32) | 是 |
| `name` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>pricing_configuration_audits · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `media_type` | character varying(16) | 是 |
| `changed_by` | character varying(64) | 是 |
| `before_state` | jsonb | 是 |
| `after_state` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>provider_credentials · 7 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `provider_id` | uuid | 是 |
| `encrypted_secret` | text | 是 |
| `fingerprint` | character(64) | 是 |
| `status` | character varying(16) | 是 |
| `last_verified_at` | timestamp with time zone | 否 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (provider_id) REFERENCES model_providers(id)`

</details>

<details><summary>redemption_batches · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `plan_version_id` | uuid | 是 |
| `batch_no` | character varying(64) | 是 |
| `quantity` | integer | 是 |
| `created_by` | uuid | 否 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (created_by) REFERENCES admin_users(id)`
- `FOREIGN KEY (plan_version_id) REFERENCES plan_versions(id)`

</details>

<details><summary>redemption_codes · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `batch_id` | uuid | 是 |
| `plan_version_id` | uuid | 是 |
| `code_fingerprint` | character(64) | 是 |
| `code_slow_hash` | text | 是 |
| `status` | character varying(16) | 是 |
| `expires_at` | timestamp with time zone | 是 |
| `external_order_no` | character varying(128) | 否 |
| `allocated_at` | timestamp with time zone | 否 |
| `redeemed_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (batch_id) REFERENCES redemption_batches(id)`
- `FOREIGN KEY (plan_version_id) REFERENCES plan_versions(id)`

</details>

<details><summary>redemption_records · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `code_id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `subscription_id` | uuid | 是 |
| `redeemed_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (code_id) REFERENCES redemption_codes(id)`
- `FOREIGN KEY (subscription_id) REFERENCES subscriptions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>refund_orders · 11 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `external_order_no` | character varying(128) | 是 |
| `code_id` | uuid | 否 |
| `user_id` | uuid | 是 |
| `refund_points` | bigint | 是 |
| `status` | character varying(16) | 是 |
| `reason` | text | 否 |
| `idempotency_key` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `completed_at` | timestamp with time zone | 否 |
| `expires_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (code_id) REFERENCES redemption_codes(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>reward_setting_audits · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `revision` | bigint | 是 |
| `changed_by` | character varying(64) | 是 |
| `before_checkin` | integer | 是 |
| `after_checkin` | integer | 是 |
| `before_invite` | integer | 是 |
| `after_invite` | integer | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>role_permissions · 2 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `role_id` | uuid | 是 |
| `permission_id` | uuid | 是 |

- `FOREIGN KEY (permission_id) REFERENCES permissions(id)`
- `FOREIGN KEY (role_id) REFERENCES roles(id)`

</details>

<details><summary>roles · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `code` | character varying(64) | 是 |
| `name` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>subscriptions · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `plan_version_id` | uuid | 是 |
| `plan_code_snapshot` | character varying(32) | 是 |
| `price_cents` | integer | 是 |
| `granted_points` | integer | 是 |
| `used_points` | integer | 是 |
| `expires_at` | timestamp with time zone | 是 |
| `status` | character varying(16) | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (plan_version_id) REFERENCES plan_versions(id)`
- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>system_email_templates · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `event` | character varying(64) | 是 |
| `language` | character varying(8) | 是 |
| `subject` | character varying(200) | 是 |
| `html_body` | text | 是 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>system_mail_settings · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | smallint | 是 |
| `smtp_host` | character varying(255) | 是 |
| `smtp_port` | integer | 是 |
| `smtp_username` | character varying(320) | 是 |
| `encrypted_password` | text | 否 |
| `from_email` | character varying(320) | 是 |
| `from_name` | character varying(120) | 是 |
| `tls_mode` | character varying(16) | 是 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>system_payment_settings · 23 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | smallint | 是 |
| `enabled` | boolean | 是 |
| `provider` | character varying(16) | 是 |
| `test_mode` | boolean | 是 |
| `merchant_region` | character varying(32) | 是 |
| `currency` | character varying(3) | 是 |
| `stripe_encrypted_secret` | text | 否 |
| `stripe_encrypted_webhook_secret` | text | 否 |
| `airwallex_encrypted_client_id` | text | 否 |
| `airwallex_encrypted_client_secret` | text | 否 |
| `airwallex_encrypted_webhook_secret` | text | 否 |
| `success_url` | character varying(500) | 是 |
| `cancel_url` | character varying(500) | 是 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |
| `wechat_enabled` | boolean | 是 |
| `alipay_enabled` | boolean | 是 |
| `unionpay_enabled` | boolean | 是 |
| `visa_enabled` | boolean | 是 |
| `mastercard_enabled` | boolean | 是 |
| `gateway_configs` | jsonb | 是 |
| `payment_methods` | jsonb | 是 |
| `version` | bigint | 是 |

</details>

<details><summary>system_reward_settings · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `singleton` | boolean | 是 |
| `checkin_points` | integer | 是 |
| `invite_points` | integer | 是 |
| `revision` | bigint | 是 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>system_tag_analysis_setting_audits · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `changed_by` | character varying(128) | 否 |
| `before_state` | jsonb | 否 |
| `after_state` | jsonb | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>

<details><summary>system_tag_analysis_settings · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | smallint | 是 |
| `enabled` | boolean | 是 |
| `version` | bigint | 是 |
| `updated_by` | character varying(128) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>system_wechat_login_settings · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `singleton` | boolean | 是 |
| `enabled` | boolean | 是 |
| `website_app_id` | character varying(64) | 是 |
| `website_secret_encrypted` | text | 否 |
| `service_app_id` | character varying(64) | 是 |
| `service_secret_encrypted` | text | 否 |
| `revision` | bigint | 是 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 是 |

</details>

<details><summary>task_attempts · 23 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `task_id` | uuid | 是 |
| `attempt_no` | integer | 是 |
| `node_role` | character varying(16) | 是 |
| `provider_code` | character varying(64) | 是 |
| `provider_model_id` | character varying(128) | 是 |
| `request_snapshot` | jsonb | 是 |
| `response_status` | integer | 否 |
| `error_type` | character varying(64) | 否 |
| `duration_ms` | integer | 否 |
| `created_at` | timestamp with time zone | 是 |
| `model_endpoint_id` | uuid | 否 |
| `error_message` | text | 否 |
| `failover_reason` | text | 否 |
| `upstream_image_count` | integer | 否 |
| `upstream_request_id` | text | 否 |
| `lifecycle_state` | character varying(32) | 是 |
| `request_started_at` | timestamp with time zone | 否 |
| `response_received_at` | timestamp with time zone | 否 |
| `persistence_error` | text | 否 |
| `image_publication_id` | uuid | 否 |
| `image_publication_version` | integer | 否 |
| `unit_index` | smallint | 否 |

- `FOREIGN KEY (image_publication_id, image_publication_version, model_endpoint_id) REFERENCES image_publication_nodes(publication_id, version, endpoint_id)`
- `FOREIGN KEY (task_id, image_publication_id, image_publication_version) REFERENCES generation_tasks(id, image_publication_id, image_publication_version)`
- `FOREIGN KEY (task_id, unit_index) REFERENCES generation_image_units(task_id, unit_index)`
- `FOREIGN KEY (model_endpoint_id) REFERENCES model_endpoints(id)`
- `FOREIGN KEY (task_id) REFERENCES generation_tasks(id)`

</details>

<details><summary>user_auth_identities · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `provider` | character varying(32) | 是 |
| `provider_subject` | character varying(255) | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>user_identity_audits · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `method` | character varying(32) | 是 |
| `action` | character varying(16) | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>user_profile_audits · 4 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `changed_fields` | text[] | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>users · 11 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `email` | character varying(320) | 否 |
| `password_hash` | text | 否 |
| `status` | character varying(16) | 是 |
| `banned_until` | timestamp with time zone | 否 |
| `created_at` | timestamp with time zone | 是 |
| `updated_at` | timestamp with time zone | 是 |
| `avatar_object_key` | text | 否 |
| `nickname` | character varying(24) | 否 |
| `biography` | character varying(120) | 是 |
| `profile_updated_at` | timestamp with time zone | 否 |

</details>

<details><summary>video_catalog · 3 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `singleton` | boolean | 是 |
| `default_id` | uuid | 否 |
| `revision` | bigint | 是 |

- `FOREIGN KEY (default_id) REFERENCES video_publications(id)`

</details>

<details><summary>video_job_events · 9 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | bigint | 是 |
| `task_id` | uuid | 是 |
| `node_id` | uuid | 是 |
| `stage` | text | 是 |
| `action` | character varying(64) | 是 |
| `actor` | character varying(128) | 是 |
| `reason` | character varying(300) | 否 |
| `evidence` | character varying(300) | 否 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (node_id) REFERENCES video_publication_nodes(id)`
- `FOREIGN KEY (task_id) REFERENCES video_jobs(task_id)`

</details>

<details><summary>video_jobs · 22 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `publication_id` | uuid | 是 |
| `version` | integer | 是 |
| `node_id` | uuid | 是 |
| `stage` | text | 是 |
| `attempt` | smallint | 是 |
| `lease` | uuid | 否 |
| `lease_until` | timestamp with time zone | 否 |
| `next_run_at` | timestamp with time zone | 否 |
| `channel_digest` | character(64) | 否 |
| `upstream_id` | character varying(160) | 否 |
| `submitted_at` | timestamp with time zone | 否 |
| `accepted_at` | timestamp with time zone | 否 |
| `last_polled_at` | timestamp with time zone | 否 |
| `check_until` | timestamp with time zone | 否 |
| `poll_count` | integer | 是 |
| `storage_attempts` | integer | 是 |
| `result_secret` | text | 否 |
| `result_expires_at` | timestamp with time zone | 否 |
| `receipt` | jsonb | 否 |
| `issue` | character varying(120) | 否 |
| `updated_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (node_id, publication_id, version) REFERENCES video_publication_nodes(id, publication_id, version)`
- `FOREIGN KEY (task_id, publication_id, version) REFERENCES generation_tasks(id, video_publication_id, video_publication_version)`

</details>

<details><summary>video_material_uploads · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `kind` | text | 是 |
| `object_key` | text | 是 |
| `content_type` | text | 是 |
| `byte_size` | bigint | 是 |
| `sha256` | character(64) | 是 |
| `created_at` | timestamp with time zone | 是 |
| `expires_at` | timestamp with time zone | 是 |
| `ready` | boolean | 是 |

- `FOREIGN KEY (user_id) REFERENCES users(id)`

</details>

<details><summary>video_pricing_config · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `singleton` | boolean | 是 |
| `standard_per_second` | integer | 否 |
| `promo_per_second` | integer | 否 |
| `promo_starts_at` | timestamp with time zone | 否 |
| `promo_ends_at` | timestamp with time zone | 否 |
| `revision` | bigint | 是 |
| `updated_by` | character varying(64) | 否 |
| `updated_at` | timestamp with time zone | 否 |

</details>

<details><summary>video_publication_audits · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `actor` | character varying(128) | 是 |
| `request_id` | uuid | 是 |
| `request_digest` | character(64) | 是 |
| `publication_id` | uuid | 是 |
| `operation` | text | 是 |
| `role` | text | 否 |
| `before_default` | uuid | 否 |
| `after_state` | jsonb | 是 |
| `previous_version` | integer | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (publication_id) REFERENCES video_publications(id)`

</details>

<details><summary>video_publication_nodes · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `publication_id` | uuid | 是 |
| `version` | integer | 是 |
| `role` | text | 是 |
| `base_url` | text | 是 |
| `timeout_ms` | integer | 是 |
| `encrypted_secret` | text | 是 |
| `revoked_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (publication_id, version) REFERENCES video_publication_versions(publication_id, version)`

</details>

<details><summary>video_publication_versions · 7 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `publication_id` | uuid | 是 |
| `version` | integer | 是 |
| `draft_id` | uuid | 是 |
| `draft_version` | integer | 是 |
| `protocol` | text | 是 |
| `published_by` | character varying(128) | 是 |
| `created_at` | timestamp with time zone | 是 |

- `FOREIGN KEY (draft_id, draft_version) REFERENCES model_draft_versions(draft_id, version)`
- `FOREIGN KEY (publication_id, draft_id) REFERENCES video_publications(id, draft_id)`

</details>

<details><summary>video_publications · 6 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `draft_id` | uuid | 是 |
| `current_version` | integer | 是 |
| `enabled` | boolean | 是 |
| `sale_revision` | bigint | 是 |
| `archived_at` | timestamp with time zone | 否 |

- `FOREIGN KEY (id, current_version) REFERENCES video_publication_versions(publication_id, version) DEFERRABLE INITIALLY DEFERRED`
- `FOREIGN KEY (draft_id) REFERENCES model_drafts(id)`

</details>

<details><summary>video_task_materials · 10 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `task_id` | uuid | 是 |
| `user_id` | uuid | 是 |
| `legacy_count` | smallint | 是 |
| `position` | smallint | 是 |
| `kind` | text | 是 |
| `upload_id` | uuid | 否 |
| `encrypted_url` | text | 否 |
| `delivery_origin` | text | 否 |
| `grant_hash` | character(64) | 否 |
| `grant_until` | timestamp with time zone | 否 |

- `FOREIGN KEY (task_id) REFERENCES video_jobs(task_id)`
- `FOREIGN KEY (task_id, user_id, legacy_count) REFERENCES generation_tasks(id, user_id, reference_count)`
- `FOREIGN KEY (upload_id, user_id, kind) REFERENCES video_material_uploads(id, user_id, kind)`

</details>

<details><summary>video_worker_capabilities · 5 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `instance_id` | uuid | 是 |
| `ready` | boolean | 是 |
| `detail` | character varying(96) | 是 |
| `checked_at` | timestamp with time zone | 是 |
| `supports_materials` | boolean | 是 |

</details>

<details><summary>wechat_login_setting_audits · 8 个字段</summary>

| 字段 | 类型 | 非空 |
| --- | --- | --- |
| `id` | uuid | 是 |
| `revision` | bigint | 是 |
| `changed_by` | character varying(64) | 是 |
| `before_enabled` | boolean | 是 |
| `after_enabled` | boolean | 是 |
| `website_changed` | boolean | 是 |
| `service_changed` | boolean | 是 |
| `created_at` | timestamp with time zone | 是 |

</details>
