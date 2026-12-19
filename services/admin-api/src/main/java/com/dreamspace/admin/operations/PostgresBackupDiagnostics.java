package com.dreamspace.admin.operations;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

/**
 * Read-only inventory for PostgreSQL backup artifacts. It never invokes a backup,
 * restore, prune, database write, or remote storage operation.
 */
final class PostgresBackupDiagnostics {
  private final Path backupDirectory;
  private final String databaseName;
  private final Long freshnessMaxAgeSeconds;
  private final String freshnessPolicyStatus;
  private final String freshnessPolicyMessage;
  private final Clock clock;

  PostgresBackupDiagnostics(Path backupDirectory, String databaseName) {
    this(backupDirectory, databaseName, "", Clock.systemUTC());
  }

  PostgresBackupDiagnostics(Path backupDirectory, String databaseName, String freshnessMaxAgeHours, Clock clock) {
    this.backupDirectory = backupDirectory.toAbsolutePath().normalize();
    this.databaseName = databaseName;
    this.clock = clock == null ? Clock.systemUTC() : clock;
    String configured = freshnessMaxAgeHours == null ? "" : freshnessMaxAgeHours.trim();
    if (configured.isEmpty()) {
      this.freshnessMaxAgeSeconds = null;
      this.freshnessPolicyStatus = "not_configured";
      this.freshnessPolicyMessage = "未配置备份时效阈值，仅展示最新完整归档时间。";
    } else {
      Long seconds = parseFreshnessSeconds(configured);
      this.freshnessMaxAgeSeconds = seconds;
      if (seconds == null) {
        this.freshnessPolicyStatus = "invalid";
        this.freshnessPolicyMessage = "备份时效阈值配置无效，应为大于 0 且不超过 87600 小时的整数。";
      } else {
        this.freshnessPolicyStatus = "configured";
        this.freshnessPolicyMessage = "按配置阈值核验最新完整归档新鲜度。";
      }
    }
  }

  private static Long parseFreshnessSeconds(String value) {
    try {
      long hours = Long.parseLong(value);
      if (hours <= 0 || hours > 87600) return null;
      return Math.multiplyExact(hours, 3600L);
    } catch (RuntimeException e) {
      return null;
    }
  }

  Map<String, Object> snapshot() {
    Map<String, Object> result = new LinkedHashMap<>();
    Instant checkedAt = clock.instant();
    result.put("checkedAt", checkedAt);
    result.put("readOnly", true);
    result.put("directory", backupDirectory.toString());
    result.put("databaseName", databaseName);
    result.put("directoryExists", Files.isDirectory(backupDirectory));
    result.put("directoryReadable", Files.isReadable(backupDirectory));
    result.put("archives", List.of());
    result.put("archiveCount", 0);
    result.put("completeCount", 0L);
    result.put("invalidCount", 0L);
    result.put("totalBytes", 0L);
    result.put("catalogVerification", "not_performed");
    result.put("restoreVerification", "not_recorded");
    result.put("verificationScope", "仅验证文件 SHA-256 和已有清单；恢复演练仅接受已登记的临时库证据，未验证生产恢复、备份时效或异地副本");
    result.put("recoveryVerification", recoveryNotRecorded("尚未登记恢复演练结果"));
    result.put("freshnessPolicyStatus", freshnessPolicyStatus);
    result.put("freshnessMaxAgeSeconds", freshnessMaxAgeSeconds);
    result.put("freshnessStatus", "not_available");
    result.put("freshnessMessage", freshnessPolicyMessage);
    if (databaseName == null || !databaseName.matches("[A-Za-z0-9_.-]+")) {
      result.put("status", "critical");
      result.put("message", "备份数据库名称配置无效");
      return result;
    }

    if (!Files.isDirectory(backupDirectory)) {
      result.put("status", "unavailable");
      result.put("message", "备份目录不存在，尚未发现本机归档");
      return result;
    }
    if (!Files.isReadable(backupDirectory)) {
      result.put("status", "critical");
      result.put("message", "备份目录不可读，无法核验归档");
      return result;
    }

    try {
      FileStore store = Files.getFileStore(backupDirectory);
      result.put("availableBytes", store.getUsableSpace());
      result.put("totalCapacityBytes", store.getTotalSpace());
    } catch (IOException e) {
      result.put("availableBytes", null);
      result.put("totalCapacityBytes", null);
    }

    List<Map<String, Object>> archives = new ArrayList<>();
    String prefix = databaseName + "-";
    try (Stream<Path> files = Files.list(backupDirectory)) {
      files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
          .filter(path -> path.getFileName().toString().startsWith(prefix))
          .filter(path -> path.getFileName().toString().substring(prefix.length()).matches("[0-9]{8}T[0-9]{6}Z\\.dump"))
          .sorted(Comparator.comparing(path -> path.getFileName().toString()))
          .forEach(path -> archives.add(inspect(path)));
    } catch (IOException e) {
      result.put("status", "critical");
      result.put("message", "读取备份目录失败，未返回归档明细");
      return result;
    }

    long complete = archives.stream().filter(row -> "complete".equals(row.get("state"))).count();
    long invalid = archives.size() - complete;
    long totalBytes = archives.stream().mapToLong(row -> ((Number) row.get("sizeBytes")).longValue()).sum();
    Map<String, Object> latest = archives.stream()
        .filter(row -> "complete".equals(row.get("state")))
        .max(Comparator.comparing(row -> String.valueOf(row.get("modifiedAt"))))
        .orElse(null);
    result.put("archives", archives);
    result.put("archiveCount", archives.size());
    result.put("completeCount", complete);
    result.put("invalidCount", invalid);
    result.put("totalBytes", totalBytes);
    result.put("latestCompleteArchive", latest == null ? null : latest.get("file"));
    result.put("latestCompleteModifiedAt", latest == null ? null : latest.get("modifiedAt"));
    Map<String, Object> freshness = inspectFreshness(latest, checkedAt);
    result.put("freshnessStatus", freshness.get("status"));
    result.put("freshnessMessage", freshness.get("message"));
    result.put("latestCompleteAgeSeconds", freshness.get("ageSeconds"));
    Map<String, Object> recovery = inspectRecovery(archives);
    result.put("recoveryVerification", recovery);
    result.put("restoreVerification", recovery.get("status"));
    String freshnessStatus = String.valueOf(freshness.get("status"));
    String status = archives.isEmpty() ? "warning" : invalid > 0 || complete == 0 ? "critical" : "healthy";
    if ("invalid".equals(freshnessPolicyStatus)) status = "critical";
    else if ("stale".equals(freshnessStatus) || "unknown".equals(freshnessStatus) || "future_timestamp".equals(freshnessStatus)) {
      if ("healthy".equals(status)) status = "warning";
    }
    result.put("status", status);
    result.put("message", archives.isEmpty() ? "备份目录存在，但尚未发现当前数据库的归档" :
        invalid > 0 ? "发现异常备份归档，请查看明细" :
        "stale".equals(freshnessStatus) ? "文件校验通过，但最新完整归档已超过配置时效阈值" :
        "invalid".equals(freshnessPolicyStatus) ? "文件校验通过，但备份时效阈值配置无效" :
        "文件校验通过；恢复能力以独立演练证据为准");
    return result;
  }

  private Map<String, Object> inspectFreshness(Map<String, Object> latest, Instant checkedAt) {
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("status", "not_available");
    result.put("ageSeconds", null);
    result.put("message", freshnessPolicyMessage);
    if ("invalid".equals(freshnessPolicyStatus)) {
      result.put("status", "invalid_policy");
      return result;
    }
    if (latest == null || latest.get("modifiedAt") == null) {
      result.put("message", "尚无完整归档，无法核验备份新鲜度。");
      return result;
    }
    try {
      Instant modifiedAt = Instant.parse(String.valueOf(latest.get("modifiedAt")));
      if (modifiedAt.isAfter(checkedAt)) {
        result.put("status", "future_timestamp");
        result.put("message", "最新完整归档时间晚于诊断时间，请检查主机时钟或归档时间。");
        return result;
      }
      long ageSeconds = Math.max(0L, Duration.between(modifiedAt, checkedAt).getSeconds());
      result.put("ageSeconds", ageSeconds);
      if (freshnessMaxAgeSeconds == null) {
        result.put("status", "not_configured");
        return result;
      }
      if (ageSeconds > freshnessMaxAgeSeconds) {
        result.put("status", "stale");
        result.put("message", "最新完整归档已超过配置的备份时效阈值。");
      } else {
        result.put("status", "fresh");
        result.put("message", "最新完整归档处于配置的备份时效阈值内。");
      }
      return result;
    } catch (RuntimeException e) {
      result.put("status", "unknown");
      result.put("message", "最新完整归档时间无法解析，无法核验备份新鲜度。");
      return result;
    }
  }

  private Map<String, Object> inspectRecovery(List<Map<String, Object>> archives) {
    Path evidence = backupDirectory.resolve("recovery-drill.properties");
    if (!Files.isRegularFile(evidence, LinkOption.NOFOLLOW_LINKS)) return recoveryNotRecorded("尚未登记恢复演练结果");
    try {
      Map<String, String> values = parseManifest(evidence);
      if (!"1".equals(values.get("schema_version")) || !"passed".equals(values.get("status"))
          || !"temporary_database".equals(values.get("scope"))) {
        return recoveryInvalid("恢复演练记录格式或范围无效");
      }
      String verifiedAt = values.get("verified_at");
      if (Instant.parse(verifiedAt).isAfter(Instant.now())) return recoveryInvalid("恢复演练时间晚于当前时间");
      String archiveFile = values.get("archive_file");
      String archiveSha = values.get("archive_sha256");
      if (archiveFile == null || archiveSha == null || !archiveSha.matches("[0-9a-fA-F]{64}")) {
        return recoveryInvalid("恢复演练记录缺少归档绑定信息");
      }
      Map<String, Object> archive = archives.stream().filter(row -> archiveFile.equals(row.get("file"))).findFirst().orElse(null);
      if (archive == null || !"complete".equals(archive.get("state")) || !archiveSha.equalsIgnoreCase(String.valueOf(archive.get("sha256")))) {
        return recoveryInvalid("恢复演练记录绑定的归档不存在或校验已变化");
      }
      Map<String, Object> counts = new LinkedHashMap<>();
      for (String table : List.of("generation_tasks", "credit_transactions", "outbox_events", "inbox_events")) {
        String source = values.get("source_" + table);
        String restored = values.get("restored_" + table);
        if (source == null || restored == null || !source.matches("\\d+") || !restored.matches("\\d+") || !source.equals(restored)) {
          return recoveryInvalid("恢复演练核心表计数缺失或不一致");
        }
        counts.put(table, Long.parseLong(source));
      }
      Map<String, Object> result = new LinkedHashMap<>();
      result.put("status", "passed"); result.put("verifiedAt", verifiedAt); result.put("archiveFile", archiveFile);
      result.put("archiveSha256", archiveSha.toLowerCase(Locale.ROOT)); result.put("scope", "temporary_database"); result.put("coreTableCounts", counts);
      result.put("message", "已在临时数据库完成恢复并核对核心表计数；这不等同于生产恢复验收");
      return result;
    } catch (Exception e) {
      return recoveryInvalid("恢复演练记录不可读或已损坏");
    }
  }

  private static Map<String, Object> recoveryNotRecorded(String message) {
    Map<String, Object> result = new LinkedHashMap<>(); result.put("status", "not_recorded"); result.put("message", message); return result;
  }

  private static Map<String, Object> recoveryInvalid(String message) {
    Map<String, Object> result = new LinkedHashMap<>(); result.put("status", "invalid"); result.put("message", message); return result;
  }

  private Map<String, Object> inspect(Path archive) {
    Map<String, Object> row = new LinkedHashMap<>();
    String file = archive.getFileName().toString();
    Path checksum = archive.resolveSibling(file + ".sha256");
    Path manifest = archive.resolveSibling(file + ".manifest");
    long size = sizeOf(archive);
    row.put("file", file);
    row.put("sizeBytes", size);
    row.put("modifiedAt", modifiedAt(archive));
    row.put("checksumFile", Files.isRegularFile(checksum, LinkOption.NOFOLLOW_LINKS));
    row.put("manifestFile", Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS));
    String state = "complete";
    String reason = "";
    String actualSha = null;
    try {
      if (!Files.isRegularFile(checksum, LinkOption.NOFOLLOW_LINKS)) {
        state = "missing_checksum";
        reason = "缺少 SHA-256 校验文件";
      } else {
        actualSha = sha256(archive);
        if (Files.size(checksum) > 4096) throw new IOException("Oversized checksum");
        String checksumText = Files.readString(checksum, StandardCharsets.UTF_8).strip();
        String[] fields = checksumText.split("[ \t]+", 2);
        String expected = fields[0];
        String target = fields.length == 2 ? fields[1].replaceFirst("^\\*", "") : "";
        boolean targetMatches = file.equals(target);
        if (!targetMatches && target.startsWith("/")) {
          try { targetMatches = archive.toAbsolutePath().normalize().equals(Path.of(target).toAbsolutePath().normalize()); }
          catch (InvalidPathException ignored) { targetMatches = false; }
        }
        if (fields.length != 2 || !targetMatches || !expected.matches("[0-9a-fA-F]{64}")) {
          throw new IOException("Checksum target mismatch");
        }
        if (!actualSha.equalsIgnoreCase(expected)) {
          state = "checksum_failed";
          reason = "SHA-256 与校验文件不一致";
        }
      }
      if ("complete".equals(state) && Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
        Map<String, String> values = parseManifest(manifest);
        if (!file.equals(values.get("archive_file")) || !actualSha.equalsIgnoreCase(values.get("sha256"))
            || !String.valueOf(size).equals(values.get("archive_size_bytes"))) {
          state = "manifest_mismatch";
          reason = "清单与归档文件不一致";
        }
      }
    } catch (IOException | RuntimeException e) {
      state = "unreadable";
      reason = "无法读取或核验归档文件";
    }
    row.put("state", state);
    row.put("reason", reason);
    row.put("sha256", actualSha);
    return row;
  }

  private static Map<String, String> parseManifest(Path path) throws IOException {
    Map<String, String> values = new HashMap<>();
    if (Files.size(path) > 16384) throw new IOException("Oversized manifest");
    for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
      int separator = line.indexOf('=');
      if (separator > 0) values.put(line.substring(0, separator), line.substring(separator + 1));
    }
    return values;
  }

  private static long sizeOf(Path path) {
    try { return Files.size(path); } catch (IOException e) { return 0L; }
  }

  private static String modifiedAt(Path path) {
    try { return Files.getLastModifiedTime(path).toInstant().toString(); }
    catch (IOException e) { return null; }
  }

  private static String sha256(Path path) throws IOException {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try (var input = Files.newInputStream(path)) {
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) >= 0) if (read > 0) digest.update(buffer, 0, read);
      }
      StringBuilder result = new StringBuilder(64);
      for (byte value : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", value));
      return result.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
