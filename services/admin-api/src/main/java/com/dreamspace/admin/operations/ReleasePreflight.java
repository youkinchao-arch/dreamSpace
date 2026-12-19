package com.dreamspace.admin.operations;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Inventories deployment evidence only; never executes scripts, migrations or rollback. */
final class ReleasePreflight {
  private final Path workspace;
  private final Path manifest;
  private final ObjectMapper json = new ObjectMapper();

  ReleasePreflight(Path workspace) { this(workspace, workspace.resolve(".runtime/release-manifest.json")); }
  ReleasePreflight(Path workspace, Path manifest) { this.workspace = workspace; this.manifest = manifest; }

  Map<String, Object> snapshot(JdbcTemplate jdbc) {
    List<Map<String, Object>> checks = new ArrayList<>();
    for (String service : List.of("user-api", "admin-api", "generation-worker")) checks.add(jarCheck(service));
    for (String app : List.of("user-web", "admin-web")) {
      boolean present = readable("apps/" + app + "/dist/index.html");
      checks.add(check(app, app + " 页面产物", present ? "healthy" : "critical",
          present ? "已发现非空的构建入口；未验证其引用资源或运行进程版本。" : "构建入口缺失、为空或不可读。",
          "发布时归档完整 dist 目录并核验资源清单。"));
    }
    boolean startup = readable("scripts/start.sh")
        && readable("config/application-dev.yml");
    checks.add(check("startup", "本地启动配置", startup ? "warning" : "critical",
        startup ? "本地启动脚本和开发配置可读；不代表生产启动配置已验收。" : "本地启动脚本或开发配置缺失。",
        "为目标环境登记启动命令和配置版本；密钥仅记录引用，不归档明文。"));
    checks.add(migrationCheck(jdbc));
    checks.add(manifestCheck());
    checks.add(check("rollback_evidence", "回滚目标与演练", "warning",
        "本预检尚未接入旧版本产物、数据库兼容性及恢复演练证据，无法确认可安全回滚。",
        "发布前指定旧版本及校验和，验证新旧数据库兼容性、备份恢复和任务排空方案，再执行独立演练。"));
    boolean critical = checks.stream().anyMatch(c -> "critical".equals(c.get("status")));
    return Map.of("checkedAt", OffsetDateTime.now(), "readOnly", true,
        "status", critical ? "critical" : "warning",
        "rollbackVerified", false, "checks", checks,
        "message", "仅核查当前部署目录的可读证据；未执行发布或回滚，不能据此认定可安全回滚。");
  }

  private Map<String, Object> jarCheck(String service) {
    String relative = "services/" + service + "/target/" + service + "-0.1.0-SNAPSHOT.jar";
    if (!readable(relative)) return check(service, service + " 后端产物", "critical", "当前启动脚本引用的 JAR 缺失、为空或不可读。", "重新构建并核对启动脚本引用的产物。");
    try (JarFile jar = new JarFile(workspace.resolve(relative).toFile())) {
      var manifest = jar.getManifest();
      String version = manifest == null ? null : manifest.getMainAttributes().getValue("Implementation-Version");
      String startClass = manifest == null ? null : manifest.getMainAttributes().getValue("Start-Class");
      if (startClass == null || version == null || !version.matches("[A-Za-z0-9._+\\-]{1,80}")) {
        return check(service, service + " 后端产物", "critical", "JAR 缺少有效的版本或 Spring Boot 启动元数据。", "核对可执行构建产物及版本元数据。");
      }
      return check(service, service + " 后端产物", "warning", "磁盘产物版本：" + version + "；未核对运行进程，也未登记不可变发布编号及校验和。", "建立完整发布清单，确保运行版本与归档产物一致。");
    } catch (IOException | SecurityException e) {
      return check(service, service + " 后端产物", "critical", "JAR 无法读取或不是有效归档。", "检查文件权限及构建完整性。");
    }
  }

  private Map<String, Object> manifestCheck() {
    if (!Files.isRegularFile(manifest) || !Files.isReadable(manifest)) {
      return check("release_manifest", "发布产物清单", "warning", "未发现发布清单；当前只能证明构建目录存在，不能证明运行产物未被替换。", "构建完成后运行 scripts/create-release-manifest.py，并将清单与发布归档一并保存。");
    }
    try {
      if (Files.size(manifest) > 2 * 1024 * 1024) throw new IOException("manifest too large");
      Map<String, Object> root = json.readValue(manifest.toFile(), new TypeReference<>() {});
      Object releaseId = root.get("releaseId");
      Object rawArtifacts = root.get("artifacts");
      if (!(releaseId instanceof String id) || !id.matches("[A-Za-z0-9_-]{8,80}") || !(rawArtifacts instanceof List<?> list) || list.isEmpty()) {
        return check("release_manifest", "发布产物清单", "critical", "发布清单格式不完整或没有产物记录。", "重新生成清单并保留原子写入的完整文件。");
      }
      int matched = 0;
      for (Object raw : list) {
        if (!(raw instanceof Map<?, ?> item)) throw new IOException("invalid artifact");
        String relative = string(item.get("path"));
        String expectedHash = string(item.get("sha256"));
        long expectedSize = number(item.get("sizeBytes"));
        Path file = safeResolve(relative);
        if (!readable(relative) || Files.size(file) != expectedSize || !expectedHash.matches("[0-9a-fA-F]{64}") || !expectedHash.equalsIgnoreCase(sha256(file))) {
          return check("release_manifest", "发布产物清单", "critical", "发布清单与当前产物不一致（存在缺失、大小或 SHA-256 不匹配）。", "停止发布，重新构建并核对产物清单；不要覆盖现有归档。");
        }
        matched++;
      }
      return check("release_manifest", "发布产物清单", "healthy", "清单 " + id + " 已核对，" + matched + " 个产物与当前文件大小和 SHA-256 一致。", "发布时将清单与对应归档绑定保存，并在启动前再次核对。");
    } catch (IOException | RuntimeException e) {
      return check("release_manifest", "发布产物清单", "critical", "发布清单不可读取或校验失败。", "重新生成清单并检查文件权限、JSON 格式和产物完整性。");
    }
  }

  private Path safeResolve(String relative) throws IOException {
    if (relative == null || relative.isBlank()) throw new IOException("empty artifact path");
    Path candidate = Path.of(relative);
    if (candidate.isAbsolute() || candidate.normalize().startsWith("..")) throw new IOException("unsafe artifact path");
    return workspace.resolve(candidate).normalize();
  }

  private static String string(Object value) throws IOException {
    if (!(value instanceof String text) || text.isBlank()) throw new IOException("invalid string");
    return text;
  }

  private static long number(Object value) throws IOException {
    if (!(value instanceof Number number)) throw new IOException("invalid number");
    return number.longValue();
  }

  private static String sha256(Path path) throws IOException {
    try {
      var digest = java.security.MessageDigest.getInstance("SHA-256");
      try (var input = Files.newInputStream(path)) {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) >= 0) if (read > 0) digest.update(buffer, 0, read);
      }
      StringBuilder result = new StringBuilder(64);
      for (byte value : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", value));
      return result.toString();
    } catch (java.security.NoSuchAlgorithmException e) { throw new IOException("SHA-256 unavailable", e); }
  }

  private Map<String, Object> migrationCheck(JdbcTemplate jdbc) {
    List<Path> migrationFiles;
    try (var paths = Files.list(workspace.resolve("database/migrations"))) {
      migrationFiles = paths.filter(p -> p.getFileName().toString().matches("V[0-9]+__.+\\.sql") && Files.isRegularFile(p))
          .sorted((left, right) -> {
            int leftVersion = migrationNumber(left.getFileName().toString());
            int rightVersion = migrationNumber(right.getFileName().toString());
            int byVersion = Integer.compare(leftVersion, rightVersion);
            return byVersion != 0 ? byVersion : left.getFileName().toString().compareTo(right.getFileName().toString());
          }).toList();
    } catch (IOException | SecurityException e) {
      return check("migrations", "数据库迁移证据", "critical", "本地迁移目录不可读；无法核对迁移来源。", "提供本次发布对应的迁移文件与执行记录。");
    }
    if (migrationFiles.isEmpty()) return check("migrations", "数据库迁移证据", "critical", "本地迁移目录没有版本化 SQL 文件。", "提供本次发布对应的迁移文件与执行记录。");

    Map<String, Object> manifestEvidence = migrationManifestCheck(migrationFiles);
    String manifestStatus = String.valueOf(manifestEvidence.get("status"));
    String manifestDetail = String.valueOf(manifestEvidence.get("detail"));
    String manifestRemediation = String.valueOf(manifestEvidence.get("remediation"));
    try {
      Map<String, Object> metadata = jdbc.queryForMap("""
          select exists (select 1 from information_schema.tables
            where table_schema=current_schema() and table_name in ('flyway_schema_history','databasechangelog')) as history_present,
            exists (select 1 from information_schema.columns
              where table_schema=current_schema() and table_name='operations_alerts' and column_name='notification_epoch') as operations_alert_epoch_present,
            exists (select 1 from information_schema.tables
              where table_schema=current_schema() and table_name='operations_alert_deliveries') as operations_alert_deliveries_present
          """);
      boolean history = Boolean.TRUE.equals(metadata.get("history_present"));
      boolean alertEpoch = Boolean.TRUE.equals(metadata.get("operations_alert_epoch_present"));
      boolean alertDeliveries = Boolean.TRUE.equals(metadata.get("operations_alert_deliveries_present"));
      boolean webhookSchemaReady = alertEpoch && alertDeliveries;
      String webhookEvidence = webhookSchemaReady
          ? "Webhook 告警投递表结构已存在。"
          : "Webhook 告警投递表结构尚未就绪（需要执行 V31；当前不会发送网络通知）。";
      String detail = "本地包含 " + migrationFiles.size() + " 个迁移文件；" + manifestDetail
          + (history ? "发现迁移账本表，但尚未校验执行结果、顺序或校验和。" : "未发现 Flyway/Liquibase 迁移账本，无法证明哪些迁移已执行。")
          + webhookEvidence;
      String remediation = manifestStatus.equals("critical") ? manifestRemediation
          : "逐项核对已执行迁移与校验和；" + manifestRemediation
              + (webhookSchemaReady ? "" : "在隔离数据库先验证 V31，再按发布流程执行迁移并重启 admin-api。");
      return check("migrations", "数据库迁移证据", manifestStatus.equals("critical") ? "critical" : "warning", detail, remediation);
    } catch (DataAccessException e) {
      return check("migrations", "数据库迁移证据", "critical", "数据库元数据查询失败，迁移状态未知；" + manifestDetail, "恢复数据库只读访问后重新预检；" + manifestRemediation);
    }
  }

  private Map<String, Object> migrationManifestCheck(List<Path> migrationFiles) {
    Path path = workspace.resolve(".runtime/migration-manifest.json");
    if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
      return check("migration_manifest", "迁移文件清单", "warning", "未发现迁移文件清单，无法证明发布时 SQL 文件未被替换。", "构建发布证据时运行 scripts/create-migration-manifest.py，并将清单与发布归档一并保存。");
    }
    try {
      if (Files.size(path) > 2 * 1024 * 1024) throw new IOException("migration manifest too large");
      Map<String, Object> root = json.readValue(path.toFile(), new TypeReference<>() {});
      if (!(root.get("schema") instanceof Number schema) || schema.intValue() != 1) throw new IOException("unsupported schema");
      if (!(root.get("migrations") instanceof List<?> entries) || entries.isEmpty()) throw new IOException("invalid migrations");
      if (entries.size() != migrationFiles.size()) throw new IOException("migration count mismatch");
      for (int index = 0; index < migrationFiles.size(); index++) {
        if (!(entries.get(index) instanceof Map<?, ?> entry)) throw new IOException("invalid migration entry");
        String relative = string(entry.get("path"));
        long expectedSize = number(entry.get("sizeBytes"));
        String expectedHash = string(entry.get("sha256"));
        Path file = safeResolve(relative);
        Path expectedFile = migrationFiles.get(index).toAbsolutePath().normalize();
        if (!file.toAbsolutePath().normalize().equals(expectedFile)
            || !readable(relative) || Files.size(file) != expectedSize
            || !expectedHash.matches("[0-9a-fA-F]{64}")
            || !expectedHash.equalsIgnoreCase(sha256(file))) {
          throw new IOException("migration mismatch");
        }
      }
      return check("migration_manifest", "迁移文件清单", "healthy", "迁移清单已核对，" + entries.size() + " 个 SQL 文件的路径、大小和 SHA-256 与当前目录一致。", "发布时将迁移清单与对应产物绑定保存，并在启动前再次核对。");
    } catch (IOException | RuntimeException e) {
      return check("migration_manifest", "迁移文件清单", "critical", "迁移清单不可读取或与当前 SQL 文件不一致。", "停止发布，重新生成 scripts/create-migration-manifest.py 的清单并核对迁移来源。");
    }
  }

  private static int migrationNumber(String name) {
    int separator = name.indexOf("__");
    try { return Integer.parseInt(name.substring(1, separator)); }
    catch (RuntimeException e) { return Integer.MAX_VALUE; }
  }

  private boolean readable(String relative) {
    Path file = workspace.resolve(relative);
    try { return Files.isRegularFile(file) && Files.isReadable(file) && Files.size(file) > 0; }
    catch (IOException | SecurityException e) { return false; }
  }

  private static Map<String, Object> check(String code, String name, String status, String detail, String remediation) {
    return Map.of("code", code, "name", name, "status", status, "detail", detail, "remediation", remediation);
  }
}
