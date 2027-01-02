package com.dreamspace.host;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import static com.dreamspace.host.HostCheck.*;

/** PostgreSQL 15+. Uses one connection, transaction and transaction-scoped lock for the entire batch. */
final class Database {
  private record Migration(int version, String file, String digest, String sql) {}
  private static final Pattern VERSION = Pattern.compile("V([1-9][0-9]*)__[-a-zA-Z0-9_]+\\.sql");
  private static final Pattern TX = Pattern.compile("(?im)^\\s*(?:BEGIN|COMMIT|ROLLBACK|START TRANSACTION|ABORT)\\s*;");
  private static String sha(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  private static List<Migration> inventory() throws Exception {
    var root = Path.of("database", "migrations");
    var manifest = new ObjectMapper().readTree(Path.of(".runtime/migration-manifest.json").toFile());
    var items = manifest.path("migrations");
    require(manifest.path("schema").asInt() == 1 && items.isArray() && !items.isEmpty(), "无有效迁移清单");
    try (var files = Files.list(root)) {
      require(files.filter(p -> p.toString().endsWith(".sql")).count() == items.size(), "迁移清单与 SQL 数量不符");
    }
    List<Migration> result = new ArrayList<>();
    int last = 0;
    for (var item : items) {
      Path path = Path.of(item.path("path").asText());
      String name = path.getFileName().toString();
      var matcher = VERSION.matcher(name);
      require(matcher.matches() && path.equals(root.resolve(name)) && !Files.isSymbolicLink(path), "迁移文件名或位置不合法");
      int version = Integer.parseInt(matcher.group(1));
      require(version > last, "迁移必须严格递增且版本唯一");
      last = version;
      var bytes = Files.readAllBytes(path);
      var digest = sha(bytes);
      require(bytes.length > 0 && bytes.length == item.path("sizeBytes").asLong()
          && digest.equals(item.path("sha256").asText()), "迁移文件与清单不一致 V" + version);
      String sql = new String(bytes, StandardCharsets.UTF_8).strip();
      // V15 already carries its own outer transaction. Keep its original bytes for the ledger.
      if (name.equals("V15__persistent_generation_sessions.sql")) {
        require(sql.startsWith("BEGIN;") && sql.endsWith("COMMIT;"), "V15 事务边界异常");
        sql = sql.substring("BEGIN;".length(), sql.length() - "COMMIT;".length());
      }
      require(!TX.matcher(sql).find(), "迁移包含未支持的事务控制 V" + version);
      result.add(new Migration(version, name, digest, sql));
    }
    return result;
  }

  private static String executionSql(Migration migration) {
    // V51 allows 128 characters before the display suffix. Keep the published V52 bytes
    // and ledger digest intact; adapt only this exact statement when applying it.
    String sql = migration.sql;
    if (!migration.file.equals("V52__multi_ai_tag_models.sql")
        || !migration.digest.equals("7c6c34150538db20039ea48bb5b6160568dc602daee03821204a2b53906da1b8")) {
      return sql;
    }
    String display = "CASE WHEN trim(provider_name) <> '' THEN trim(provider_name) || ' 标签分析' ELSE 'AI 标签分析' END";
    int index = sql.indexOf(display);
    require(index >= 0 && index == sql.lastIndexOf(display), "V52 标签模型显示名称表达式异常");
    return sql.replace(display, """
        CASE WHEN trim(provider_name) = '' THEN 'AI 标签分析'
             WHEN char_length(trim(provider_name) || ' 标签分析') > 128 THEN trim(provider_name)
             ELSE trim(provider_name) || ' 标签分析' END""");
  }

  private static boolean query(Connection db, String sql) throws SQLException {
    try (var s = db.createStatement(); var r = s.executeQuery(sql)) {
      return r.next() && r.getBoolean(1);
    }
  }

  @FunctionalInterface
  interface AdminSetup {
    boolean initialize(Connection db) throws SQLException;
  }

  static void run(String mode, AdminSetup setup) throws Exception {
    require(Set.of("init", "verify", "bootstrap", "upgrade").contains(mode), "未知数据库操作");
    boolean control = Set.of("all", "admin").contains(env("DS_ROLE"));
    boolean verify = mode.equals("verify");
    require(verify || (control && setup != null), "仅管理机可初始化或升级数据库");
    List<Migration> inventory = inventory();
    var cluster = UUID.fromString(env("DS_CLUSTER_ID"));
    var node = UUID.fromString(env("DS_NODE_ID"));
    var fingerprint = sha(env("ADMIN_CREDENTIAL_ENCRYPTION_KEY").getBytes(StandardCharsets.US_ASCII));
    DriverManager.setLoginTimeout(12);
    try (var db = DriverManager.getConnection(env("DATABASE_URL"), env("DATABASE_USERNAME"), env("DATABASE_PASSWORD"))) {
      db.setReadOnly(verify);
      db.setAutoCommit(false);
      try (var s = db.createStatement()) {
        require(db.getMetaData().getDatabaseMajorVersion() >= 15, "需要 PostgreSQL 15 或更高版本");
        s.execute("SET LOCAL lock_timeout='20s'");
        s.execute("SET LOCAL statement_timeout='5min'");
        require(query(db, "SELECT current_schema()='public' AND current_setting('server_encoding')='UTF8'"),
            "请使用 UTF8 的 public 默认 schema 专库");
        s.execute("SELECT pg_advisory_xact_lock(182851541, 7032215)");
        boolean existing = query(db, "SELECT to_regclass('public.dreamspace_schema_history') IS NOT NULL");
        if (!existing) {
          require(mode.equals("init"), "未找到安装账本，禁止自动接管现有数据库，先核对地址和备份");
          require(!query(db, """
              SELECT EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname <> 'information_schema'
                  AND c.relkind IN ('r','p','S','v','m','f'))
              """), "已有数据表且无安装账本，请改用专用空库");
          s.execute("""
              CREATE TABLE public.dreamspace_deployment (
                singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
                cluster_id uuid NOT NULL, admin_node_id uuid NOT NULL,
                key_digest char(64) NOT NULL, installed_at timestamptz NOT NULL DEFAULT now())
              """);
          s.execute("""
              CREATE TABLE public.dreamspace_schema_history (
                version integer PRIMARY KEY, filename text UNIQUE NOT NULL,
                sha256 char(64) NOT NULL, applied_at timestamptz NOT NULL DEFAULT clock_timestamp())
              """);
          try (var row = db.prepareStatement("INSERT INTO public.dreamspace_deployment(cluster_id,admin_node_id,key_digest) VALUES (?,?,?)")) {
            row.setObject(1, cluster);
            row.setObject(2, node);
            row.setString(3, fingerprint);
            row.executeUpdate();
          }
        }
        try (var row = s.executeQuery("SELECT cluster_id,admin_node_id,key_digest FROM public.dreamspace_deployment WHERE singleton")) {
          require(row.next() && cluster.equals(row.getObject(1)) && fingerprint.equals(row.getString(3)),
              "环境标识或凭据加密密钥不一致，请使用本环境的加入文件或原始密钥备份");
          require(!control || node.equals(row.getObject(2)), "本环境已有管理机，禁止启动第二套管理面");
        }
        int applied = 0;
        try (var rows = s.executeQuery("SELECT version,filename,sha256 FROM public.dreamspace_schema_history ORDER BY version")) {
          while (rows.next()) {
            require(applied < inventory.size(), "数据库比本地迁移新，拒绝自动降级");
            Migration expected = inventory.get(applied++);
            require(rows.getInt(1) == expected.version && rows.getString(2).equals(expected.file)
                && rows.getString(3).equals(expected.digest), "迁移顺序或内容发生变化 V" + expected.version);
          }
        }
        require(!existing || applied > 0, "已有账本为空，需人工核实");
        require(applied == inventory.size() || !existing || mode.equals("upgrade"), "请在管理机按升级流程先执行新增迁移");
        for (var migration : inventory.subList(applied, inventory.size())) {
          stage = "数据库迁移 V" + migration.version;
          s.execute(executionSql(migration));
          try (var row = db.prepareStatement("INSERT INTO public.dreamspace_schema_history(version,filename,sha256) VALUES (?,?,?)")) {
            row.setInt(1, migration.version);
            row.setString(2, migration.file);
            row.setString(3, migration.digest);
            row.executeUpdate();
          }
        }
        require(query(db, """
            SELECT to_regclass('public.users') IS NOT NULL AND to_regclass('public.admin_users') IS NOT NULL
              AND to_regclass('public.generation_tasks') IS NOT NULL AND to_regclass('public.inbox_events') IS NOT NULL
              AND to_regclass('public.outbox_events') IS NOT NULL
            """), "核心表缺失，请检查数据库与恢复记录");
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V56__generation_tag_analysis.sql"))) {
          stage = "V56 标签分析结构核验";
          // Validate the worker's prerequisites before committing a migration or switching any node.
          require(query(db, """
              SELECT to_regclass('public.ai_tag_model_configs') IS NOT NULL
                AND to_regclass('public.generation_task_lifecycle_events') IS NOT NULL
                AND to_regclass('public.generation_tag_analyses_due_idx') IS NOT NULL
                AND to_regclass('public.generation_privacy_audits_task_idx') IS NOT NULL
                AND EXISTS (SELECT 1 FROM public.system_tag_analysis_settings WHERE id=1)
                AND EXISTS (SELECT 1 FROM pg_trigger
                  WHERE tgrelid='public.generation_tasks'::regclass
                    AND tgname='generation_task_lifecycle_event_trigger' AND tgenabled IN ('O','A'))
                AND (SELECT count(*) FROM pg_attribute
                     WHERE attrelid=to_regclass('public.generation_tag_analyses') AND NOT attisdropped
                       AND attname IN ('task_id','settings_version','model_id','model_version','status',
                         'attempts','claim_token','due_at','tags','failure_code','created_at','updated_at'))=12
              """), "V56 标签分析表、索引、系统设置或任务事件记录不完整，请核对恢复副本和迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V57__tag_analysis_responses_protocol.sql"))) {
          stage = "V57 标签模型协议核验";
          // A model update also writes the legacy mirror. Verify both without writing a probe row.
          require(query(db, """
              SELECT count(*)=2 FROM pg_constraint c
              JOIN pg_attribute a ON a.attrelid=c.conrelid AND a.attname='protocol' AND NOT a.attisdropped
              WHERE (c.conrelid,c.conname) IN (
                  ('public.ai_tag_model_config'::regclass,'ai_tag_model_config_protocol_check'),
                  ('public.ai_tag_model_configs'::regclass,'ai_tag_model_configs_protocol_check'))
                AND c.contype='c' AND c.convalidated AND c.conkey=ARRAY[a.attnum]
                -- Ignore the casts PostgreSQL adds for varchar IN, but verify the predicate, not just the literals.
                AND regexp_replace(pg_get_expr(c.conbin,c.conrelid),
                    '::character varying|::text(\\[\\])?|[()]', '', 'g')
                    = 'protocol = ANY ARRAY[''openai_chat'', ''openai_responses'', ''custom'']'
              """), "V57 标签模型列表或兼容表的协议约束不完整，请核对恢复副本和迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V58__artwork_analysis_title.sql"))) {
          stage = "V58 作品标题核验";
          require(query(db, """
              SELECT EXISTS (SELECT 1 FROM pg_attribute a JOIN pg_constraint c ON c.conrelid=a.attrelid
                WHERE a.attrelid='public.generation_tag_analyses'::regclass AND a.attname='title'
                  AND NOT a.attisdropped AND NOT a.attnotnull AND NOT a.atthasdef
                  AND format_type(a.atttypid,a.atttypmod)='character varying(15)'
                  AND c.conname='generation_tag_analyses_title_check' AND c.contype='c' AND c.convalidated
                  AND regexp_replace(pg_get_expr(c.conbin,c.conrelid,true),'::character varying|::text','','g')
                    = $expected$title IS NULL OR status = 'succeeded' AND btrim(title) <> ''$expected$)
              """), "V58 作品标题列或约束不完整，请核对恢复副本和迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V59__model_preset_drafts.sql"))) {
          stage = "V59 模型预设和草稿核验";
          require(query(db, """
              SELECT to_regclass('public.model_drafts_updated_idx') IS NOT NULL
                AND to_regclass('public.model_draft_versions_audit_idx') IS NOT NULL
                AND (SELECT count(*) FROM pg_constraint WHERE convalidated AND contype='f' AND conrelid IN
                  ('public.model_drafts'::regclass,'public.model_draft_versions'::regclass,
                   'public.model_draft_prices'::regclass,'public.model_draft_credentials'::regclass))=4
                AND (SELECT count(*) FROM pg_constraint WHERE convalidated AND contype='u' AND conrelid IN
                  ('public.model_draft_versions'::regclass,'public.model_draft_credentials'::regclass))=2
                AND NOT EXISTS (
                  SELECT FROM (VALUES
                    ('model_drafts','id preset_code preset_version version updated_at'),
                    ('model_draft_versions','draft_id version configuration dimensions price_count missing_count missing_config promo_start promo_end changed_by created_at changes request_id request_digest'),
                    ('model_draft_credentials','id draft_id role encrypted_secret'),
                    ('model_draft_prices','draft_id version spec unit points promo')
                  ) AS expected(tbl,cols) CROSS JOIN LATERAL unnest(string_to_array(cols,' ')) col
                  WHERE NOT EXISTS (SELECT FROM pg_attribute
                    WHERE attrelid=to_regclass('public.'||tbl) AND attname=col AND NOT attisdropped))
                AND (SELECT count(*) FILTER (WHERE media='image' AND code ~ '^I(0[1-9]|[12][0-9]|3[0-2])$')=32
                    AND count(*) FILTER (WHERE media='video' AND code ~ '^V(0[1-9]|1[0-2])$')=12
                    AND sum(jsonb_array_length(definition->'modes')) FILTER (WHERE media='video')=25
                    AND bool_and(definition->'fields'->'count'='["1","2","3","4"]'::jsonb
                       AND definition->'fields'->'count' IS NOT NULL AND definition->'dimensions' IS NOT NULL
                       AND definition->>'displayName' IS NOT NULL)
                  FROM public.model_presets WHERE version=1 AND code ~ '^(I(0[1-9]|[12][0-9]|3[0-2])|V(0[1-9]|1[0-2]))$')
              """), "V59 预设、版本、价格或凭据表不完整，请检查恢复副本和迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V60__published_image_models.sql"))) {
          stage = "V60 图片模型发布与报价核验";
          require(query(db, """
              SELECT to_regclass('public.model_one_active') IS NULL
                AND NOT EXISTS (SELECT FROM (VALUES
                    ('image_publications','id model_id draft_id current_version sale_revision enabled'),
                    ('image_publication_versions','publication_id version draft_id draft_version display_name adapter provider_code provider_model_id reference_image sort_order'),
                    ('image_publication_nodes','publication_id version endpoint_id role protocol base_url credential_id timeout_ms max_retries'),
                    ('image_catalog','singleton revision default_id legacy_id'),
                    ('image_publication_audits','publication_id actor request_id operation request_digest before_state after_state'),
                    ('model_configuration_audits','request_id request_digest mutation_receipt'),
                    ('model_draft_versions','price_approved_by price_scope_digest'),
                    ('generation_tasks','image_publication_id image_publication_version image_model_name image_quote_id image_pricing_snapshot'),
                    ('task_attempts','image_publication_id image_publication_version')
                  ) expected(tbl,cols) CROSS JOIN LATERAL unnest(string_to_array(cols,' ')) col
                  WHERE NOT EXISTS (SELECT FROM pg_attribute WHERE attrelid=to_regclass('public.'||tbl)
                    AND attname=col AND NOT attisdropped))
                AND (SELECT count(*)=4 FROM pg_constraint WHERE convalidated AND contype='f'
                  AND (conrelid,conname) IN (('public.image_publications'::regclass,'image_current_version_fk'),
                    ('public.generation_tasks'::regclass,'generation_image_version_fk'),
                    ('public.task_attempts'::regclass,'attempt_published_node_fk'),
                    ('public.task_attempts'::regclass,'attempt_published_task_fk')))
                AND (SELECT count(*)=4 FROM pg_constraint WHERE convalidated AND contype='c'
                  AND (conrelid,conname) IN (('public.model_draft_versions'::regclass,'image_price_approval_ck'),
                    ('public.model_configuration_audits'::regclass,'model_configuration_mutation_ck'),
                    ('public.generation_tasks'::regclass,'generation_image_snapshot_ck'),
                    ('public.task_attempts'::regclass,'attempt_published_node_ck')))
                AND (SELECT count(*)=2 FROM pg_index WHERE indisunique AND indisvalid AND indisready
                  AND ((indexrelid=to_regclass('public.generation_image_quote_uq')
                      AND indrelid='public.generation_tasks'::regclass AND indnkeyatts=1
                      AND pg_get_indexdef(indexrelid,1,true)='image_quote_id'
                      AND pg_get_expr(indpred,indrelid,true)='image_quote_id IS NOT NULL')
                   OR (indexrelid=to_regclass('public.model_configuration_mutation_uk')
                      AND indrelid='public.model_configuration_audits'::regclass AND indnkeyatts=2
                      AND pg_get_indexdef(indexrelid,1,true)='changed_by'
                      AND pg_get_indexdef(indexrelid,2,true)='request_id'
                      AND pg_get_expr(indpred,indrelid,true)='request_id IS NOT NULL')))
                AND (SELECT count(*)=1 AND bool_and(singleton) FROM public.image_catalog)
              """), "V60 发布目录、任务快照或报价约束不完整，请核对恢复副本和迁移账本");
        }
        boolean profiles = inventory.stream().anyMatch(entry -> entry.file.equals("V62__gpt_image_profiles.sql"));
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V61__ordered_image_references.sql"))) {
          stage = "V61 多图参考与执行能力核验";
          require(query(db, """
              SELECT to_regclass('public.generation_reference_bindings') IS NOT NULL
                AND (SELECT count(*)=5 FROM pg_attribute
                     WHERE attrelid=to_regclass('public.generation_task_references')
                     AND attname IN ('task_id','user_id','position','reference_count','upload_id')
                     AND attnotnull AND NOT attisdropped)
                AND (SELECT count(*)=1 FROM pg_attribute WHERE attrelid='public.generation_tasks'::regclass
                     AND attname='reference_count' AND atttypid='smallint'::regtype AND NOT attnotnull AND NOT attisdropped)
                AND (SELECT count(*)=5 FROM pg_constraint WHERE convalidated AND contype='c'
                     AND (conrelid,conname) IN (
                       ('public.generation_tasks'::regclass,'generation_reference_count_ck'),
                       (to_regclass('public.generation_task_references'),'generation_reference_position_ck'),
                       ('public.image_publication_versions'::regclass,'%s'),
                       ('public.model_endpoints'::regclass,'image_endpoint_timeout_ck'),
                       ('public.image_publication_nodes'::regclass,'image_node_timeout_ck')))
                AND (SELECT count(*)=2 FROM pg_constraint
                     WHERE conrelid=to_regclass('public.generation_task_references') AND contype='f' AND convalidated
                       AND ((confrelid='public.generation_tasks'::regclass AND cardinality(conkey)=3)
                         OR (confrelid='public.generation_reference_uploads'::regclass AND cardinality(conkey)=2)))
                AND (SELECT count(*)=2 FROM pg_constraint
                     WHERE conrelid=to_regclass('public.generation_task_references') AND contype IN ('p','u')
                       AND convalidated AND cardinality(conkey)=2)
                AND EXISTS (SELECT FROM pg_index WHERE indisvalid AND indisready
                     AND indexrelid=to_regclass('public.generation_task_references_upload_idx')
                     AND indrelid=to_regclass('public.generation_task_references') AND indnkeyatts=2
                     AND pg_get_indexdef(indexrelid,1,true)='upload_id' AND pg_get_indexdef(indexrelid,2,true)='task_id')
              """.formatted(profiles ? "image_publication_profile_ck" : "image_publication_family_ck")), "V61 有序素材、所有者约束、节点限制或反查索引不完整，请核对恢复副本和迁移账本");
        }
        if (profiles) {
          stage = "V62 图片发布规格核验";
          require(query(db, """
              SELECT EXISTS (SELECT FROM pg_constraint c
                WHERE c.conrelid='public.image_publication_versions'::regclass AND c.contype='c' AND c.convalidated
                  AND c.conname='image_publication_profile_ck'
                  AND pg_get_constraintdef(c.oid) LIKE ALL (ARRAY[
                     '%draft_id IS NULL%','%draft_id IS NOT NULL%','%gpt_image_26_quality%','%gpt_image_25_quality%',
                     '%gpt_image_2_standard%','%gpt_image_2_quality%','%gpt-image-2.5-flare%','%gpt-image-2.5-sunburst%',
                     '%gpt-image-2.6-flare%','%gpt-image-2.6-sunburst%','%qwen_image_3%']))
                AND NOT EXISTS (SELECT FROM pg_constraint WHERE conrelid='public.image_publication_versions'::regclass
                  AND conname='image_publication_family_ck')
              """), "V62 图片协议、型号与来源约束不完整，请核对恢复副本和迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V63__ordered_image_units.sql"))) {
          stage = "V63 逐张执行核验";
          require(query(db, """
              SELECT (SELECT count(*)=8 FROM pg_attribute WHERE attrelid=to_regclass('public.generation_image_units')
                  AND NOT attisdropped AND attname IN ('task_id','unit_index','state','lease','attempt_no','object_key','object_digest','updated_at'))
                AND EXISTS (SELECT FROM pg_attribute WHERE attrelid='public.generation_tasks'::regclass
                  AND attname='per_image' AND atttypid='boolean'::regtype AND attnotnull AND NOT attisdropped)
                AND EXISTS (SELECT FROM pg_trigger WHERE tgrelid='public.generation_tasks'::regclass
                  AND tgname='generation_image_profile_guard' AND tgenabled IN ('O','A')
                  AND tgfoid=to_regprocedure('public.enforce_generation_image_profile()'))
                AND EXISTS (SELECT FROM pg_index WHERE indexrelid=to_regclass('public.generation_one_unit_in_flight')
                  AND indrelid=to_regclass('public.generation_image_units') AND indisvalid AND indisunique AND indisready
                  AND pg_get_indexdef(indexrelid,1,true)='task_id'
                  AND pg_get_expr(indpred,indrelid) LIKE ALL (ARRAY['%sending%','%received%','%unknown%']))
                AND EXISTS (SELECT FROM pg_constraint c WHERE c.conrelid='public.task_attempts'::regclass
                  AND c.confrelid=to_regclass('public.generation_image_units') AND c.contype='f' AND c.convalidated
                  AND c.conname='generation_attempt_unit_fk' AND cardinality(c.conkey)=2)
                AND EXISTS (SELECT FROM pg_constraint c WHERE c.conrelid='public.image_publication_versions'::regclass
                  AND c.conname='image_publication_profile_ck' AND c.convalidated AND pg_get_constraintdef(c.oid)
                  LIKE ALL (ARRAY['%gemini_banana%','%gemini_banana_pro%','%gemini_banana_lite%']))
              """), "V63 逐张执行、引用保护、单份租约、尝试关联或图片协议不完整，请核对恢复副本和迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V64__private_video_jobs.sql"))) {
          stage = "V64 私密视频核验";
          require(query(db, """
              SELECT (SELECT count(*)=8 FROM pg_tables WHERE schemaname='public' AND tablename IN
                ('video_catalog','video_publications','video_publication_versions','video_publication_nodes',
                 'video_publication_audits','video_worker_capabilities','video_jobs','video_job_events'))
                AND (SELECT count(*)=1 FROM video_catalog WHERE singleton)
                AND (SELECT count(*)=8 FROM pg_constraint WHERE convalidated AND (conrelid,conname) IN (
                    ('generation_tasks'::regclass,'generation_media_scope_ck'),('generation_tasks'::regclass,'video_task_version_fk'),
                    ('generation_assets'::regclass,'generation_asset_scope_fk'),('generation_assets'::regclass,'generation_asset_media_type_ck'),
                    ('video_jobs'::regclass,'video_job_task_fk'),('video_jobs'::regclass,'video_job_node_fk'),
                    ('video_jobs'::regclass,'video_job_state_ck'),('video_jobs'::regclass,'video_job_channel_uq')))
                AND EXISTS (SELECT FROM pg_index WHERE indexrelid=to_regclass('public.video_jobs_due')
                     AND indrelid='video_jobs'::regclass AND indisvalid AND indisready AND indpred IS NOT NULL)
                AND EXISTS (SELECT FROM pg_trigger WHERE tgrelid='generation_assets'::regclass AND tgname='video_asset_guard'
                     AND tgenabled IN ('O','A') AND tgfoid=to_regprocedure('public.guard_video_asset()'))
                AND (SELECT count(*)=7 FROM pg_attribute WHERE attrelid='video_jobs'::regclass AND NOT attisdropped
                    AND attname IN ('node_id','lease','lease_until','upstream_id','result_secret','result_expires_at','receipt'))
              """), "V64 视频目录、版本、私密资产、受理号或轮询队列不完整，请核对迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V65__managed_model_presets.sql"))) {
          stage = "V65 可管理预设核验";
          require(query(db, """
              SELECT (SELECT count(*)=44 FROM model_presets WHERE binding IS NULL AND version=1)
                AND NOT EXISTS (SELECT FROM model_presets p LEFT JOIN model_preset_heads h USING(code)
                    WHERE h.code IS NULL OR h.current_version<p.version)
                AND (SELECT count(*)=2 FROM pg_constraint WHERE contype='f' AND convalidated AND cardinality(conkey)=2
                    AND conrelid IN ('model_preset_heads'::regclass,'model_preset_audits'::regclass)
                    AND confrelid='model_presets'::regclass)
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='model_presets'::regclass AND convalidated
                    AND conname='model_preset_binding_ck' AND pg_get_constraintdef(oid) LIKE ALL
                      (ARRAY['%template%','%models%','%choices%']))
                AND EXISTS (SELECT FROM pg_trigger WHERE tgrelid='image_publication_versions'::regclass
                    AND tgname='image_preset_binding_guard' AND tgenabled IN ('O','A')
                    AND tgfoid=to_regprocedure('public.guard_image_preset_binding()'))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='image_publication_versions'::regclass AND convalidated
                    AND conname='image_publication_profile_ck' AND pg_get_constraintdef(oid) LIKE '%custom_template%')
              """), "V65 内置模板、版本指针、审计或发布绑定保护不完整，请核对迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V66__model_ids_and_archives.sql"))) {
          stage = "V66 中文型号及模型归档核验";
          require(query(db, """
              SELECT EXISTS (SELECT FROM pg_constraint WHERE conrelid='image_publication_versions'::regclass
                AND conname='image_publication_profile_ck' AND convalidated AND pg_get_constraintdef(oid) LIKE ALL
                  (ARRAY['%一-鿿%','%custom_template%','% ._:/-%','%gemini_%']))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='model_archives'::regclass
                  AND confrelid='models'::regclass AND contype='f' AND convalidated)
                AND (SELECT count(*)=2 FROM pg_trigger WHERE tgenabled IN ('O','A')
                  AND tgfoid=to_regprocedure('public.guard_model_archive()') AND (tgrelid,tgname) IN (
                    ('model_archives'::regclass,'model_archive_guard'), ('models'::regclass,'model_archived_write_guard')))
                AND NOT EXISTS (SELECT FROM model_archives x JOIN models m ON m.id=x.model_id
                  LEFT JOIN image_publications a ON a.model_id=m.id
                  WHERE m.status<>'disabled' OR a.enabled OR EXISTS
                    (SELECT FROM model_endpoints e WHERE e.model_id=m.id AND e.enabled))
              """), "V66 型号校验、归档保护或停用状态不完整，请核对迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V67__relay_media_contracts.sql"))) {
          stage = "V67 中转图片和视频协议核验";
          require(query(db, """
              SELECT (SELECT count(*)=2 FROM pg_constraint WHERE conrelid='model_draft_preset_history'::regclass
                AND contype='f' AND convalidated AND confrelid IN ('model_draft_versions'::regclass,'model_presets'::regclass))
                AND EXISTS (SELECT FROM pg_trigger WHERE tgrelid='model_drafts'::regclass AND tgenabled IN ('O','A')
                  AND tgname='draft_preset_history_guard' AND tgfoid=to_regprocedure('public.pin_previous_draft_preset()'))
                AND EXISTS (SELECT FROM pg_trigger WHERE tgrelid='generation_tasks'::regclass AND tgenabled IN ('O','A')
                  AND tgname='video_task_contract_guard' AND tgfoid=to_regprocedure('public.guard_video_task_contract()'))
                AND pg_get_functiondef('enforce_generation_image_profile()'::regprocedure) LIKE '%relay_image_2k%'
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='model_presets'::regclass AND convalidated
                  AND conname='model_preset_binding_ck' AND pg_get_constraintdef(oid) LIKE '%1[0-4]%'
                  AND pg_get_constraintdef(oid) LIKE ANY (ARRAY['%3[0-4]%','%3[0-9]%']))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='video_publication_versions'::regclass AND convalidated
                  AND conname='video_publication_versions_protocol_check' AND pg_get_constraintdef(oid)
                    LIKE ALL (ARRAY['%nyro_h3_video%','%nyro_muse_video%']))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='generation_tasks'::regclass AND convalidated
                  AND conname='generation_media_scope_ck' AND pg_get_constraintdef(oid) LIKE '%duration_seconds%30%')
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='generation_assets'::regclass AND convalidated
                  AND conname='generation_asset_media_type_ck' AND pg_get_constraintdef(oid) LIKE '%3500%30500%')
              """), "V67 中转协议、视频规格或草稿历史保护不完整，请核对迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V68__image_result_receipts.sql"))) {
          stage = "V68 图片取回回执核验";
          require(query(db, """
              SELECT (SELECT count(*)=3 FROM pg_constraint WHERE conrelid='generation_image_receipts'::regclass
                AND convalidated AND ((conname='image_receipt_attempt_fk' AND contype='f'
                  AND confrelid='task_attempts'::regclass)
                  OR (conname IN ('image_receipt_state_ck','image_receipt_failure_ck') AND contype='c')))
                AND (SELECT count(*)=15 FROM pg_attribute WHERE attrelid='generation_image_receipts'::regclass
                  AND NOT attisdropped AND attname IN ('task_id','attempt_no','encrypted_result','state','failure_code',
                    'auto_tries','manual_tries','revision','retry_at','lease','lease_until','requested_by','requested_at',
                    'received_at','updated_at'))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='generation_image_receipts'::regclass
                  AND contype='p' AND pg_get_constraintdef(oid)='PRIMARY KEY (task_id)')
              """), "V68 图片取回回执字段或约束不完整，请核对迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V69__media_and_model_management.sql"))) {
          stage = "V69 媒体权限与模型迁移核验";
          require(query(db, """
              SELECT (SELECT count(*)=3 FROM pg_tables WHERE schemaname='public' AND tablename IN
                ('model_transfer_audits','model_transfer_previews','catalog_upgrade_v69'))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='video_publications'::regclass
                  AND conname='video_archive_disabled_ck' AND convalidated)
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='generation_tasks'::regclass AND convalidated
                  AND conname='generation_media_scope_ck' AND pg_get_constraintdef(oid) NOT LIKE '%is_private%')
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='model_presets'::regclass AND convalidated
                  AND conname='model_preset_binding_ck' AND pg_get_constraintdef(oid) LIKE '%3[0-9]%')
                AND pg_get_functiondef('enforce_generation_image_profile()'::regprocedure)
                  LIKE ALL (ARRAY['%relay_image_grok%','%relay_image_seedream_2k%','%relay_image_qwen21%','%relay_image_z%'])
                AND EXISTS (SELECT FROM permissions WHERE code='models.transfer')
              """), "V69 模型参数、视频隐私、归档或迁移审计结构不完整，请核对迁移账本");
        }
        if (inventory.stream().anyMatch(entry -> entry.file.equals("V70__video_reference_materials.sql"))) {
          stage = "V70 视频参考素材核验";
          require(query(db, """
              SELECT EXISTS (SELECT FROM pg_attribute WHERE attrelid='video_worker_capabilities'::regclass
                AND attname='supports_materials' AND attnotnull AND NOT attisdropped)
                AND (SELECT count(*)=3 FROM pg_constraint WHERE conrelid='video_task_materials'::regclass
                  AND contype='f' AND convalidated AND confrelid IN
                  ('video_jobs'::regclass,'generation_tasks'::regclass,'video_material_uploads'::regclass))
                AND (SELECT count(*)=6 FROM pg_attribute WHERE attrelid='video_task_materials'::regclass
                  AND NOT attisdropped AND attname IN ('position','grant_hash','grant_until','encrypted_url','delivery_origin','upload_id'))
                AND EXISTS (SELECT FROM pg_constraint WHERE conrelid='video_task_materials'::regclass
                  AND contype='u' AND pg_get_constraintdef(oid)='UNIQUE (grant_hash)')
                AND (SELECT count(*)=7 FROM pg_attribute WHERE attrelid='video_material_uploads'::regclass
                  AND NOT attisdropped AND attnotnull AND attname IN ('content_type','byte_size','sha256','object_key','user_id','expires_at','ready'))
                AND to_regclass('public.video_material_expiry') IS NOT NULL
              """), "V70 视频素材归属、授权或到期清理结构不完整，请核对迁移账本");
        }
        // "bootstrap" is a management upgrade with an unchanged SQL inventory.
        // Unlike "upgrade", it cannot apply a migration missing from the ledger.
        stage = "管理账号与权限";
        boolean needsLogin = !verify && setup.initialize(db);
        String adminStatus = control ? adminStatus(db, verify) : null;
        db.commit();
        System.out.printf("PostgreSQL 已核对 %d 个迁移，最高 V%d，本次新增 %d 个。%n",
            inventory.size(), inventory.getLast().version(), inventory.size() - applied);
        if (adminStatus != null) System.out.println(adminStatus);
        if (!verify) System.out.println(needsLogin ? "ADMIN_LOGIN_CHECK_REQUIRED" : "ADMIN_BOOTSTRAP_EXISTING");
      } catch (Exception failure) {
        db.rollback();
        throw failure;
      }
    }
  }

  private static String adminStatus(Connection db, boolean verify) throws SQLException {
    if (!query(db, "SELECT EXISTS (SELECT 1 FROM public.admin_users)")) {
      require(verify, "管理员初始化未完成");
      return "管理工号表为空，请在原管理机核对初始配置后执行 sudo ./install.sh upgrade。";
    }
    if (!query(db, """
        SELECT EXISTS (SELECT 1 FROM public.role_permissions rp
          JOIN public.roles r ON r.id=rp.role_id JOIN public.permissions p ON p.id=rp.permission_id
          WHERE r.code='SUPER_ADMIN' AND p.code='admin.auth')
        """)) {
      require(verify, "未能补齐超级管理员审计权限");
      return "超级管理员缺少审计权限，请在原管理机执行 sudo ./install.sh upgrade。";
    }
    if (!query(db, """
        SELECT EXISTS (SELECT 1 FROM public.admin_users u
          JOIN public.admin_user_roles ur ON ur.admin_user_id=u.id JOIN public.roles r ON r.id=ur.role_id
          WHERE u.status='active' AND r.code='SUPER_ADMIN')
        """)) {
      return "注意，未发现启用的超级管理员。请由授权人员核查工号状态和角色，安装器不会重置账号。";
    }
    return "已核对数据库中的启用超级管理员及审计权限。";
  }
}
