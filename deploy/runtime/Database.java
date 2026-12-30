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
        // "bootstrap" is a management upgrade with an unchanged SQL inventory.
        // Unlike "upgrade", it cannot apply a migration missing from the ledger.
        stage = "管理账号与权限";
        boolean needsLogin = !verify && setup.initialize(db);
        String adminStatus = control ? adminStatus(db, verify) : null;
        db.commit();
        System.out.printf("PostgreSQL 已核对 %d 个迁移，本次新增 %d 个。%n", inventory.size(), inventory.size() - applied);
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
