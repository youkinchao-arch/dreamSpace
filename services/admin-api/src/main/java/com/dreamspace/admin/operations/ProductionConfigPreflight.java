package com.dreamspace.admin.operations;

import com.dreamspace.shared.storage.StorageProperties;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.dreamspace.shared.security.CredentialCipher;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Read-only production configuration preflight. It reports configuration gaps
 * without exposing secrets and without probing or mutating external systems.
 */
final class ProductionConfigPreflight {
  private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
  private final StorageProperties storage;
  private final Path backupDirectory;
  private final String credentialEncryptionKey;
  private final String previousCredentialKeys;
  private final String adminPassword;
  private final String adminSigningKey;
  private final String queueStream;
  private final String queueGroup;
  private final int queueBatchSize;
  private final int queueLeaseSeconds;
  private final int perUserConcurrency;
  private final int perNodeConcurrency;
  private final int platformConcurrency;
  private final int workerConcurrency;

  ProductionConfigPreflight(StorageProperties storage, Path backupDirectory,
      String credentialEncryptionKey, String adminPassword, String adminSigningKey,
      String queueStream, String queueGroup, int queueBatchSize, int queueLeaseSeconds) {
    this(storage, backupDirectory, credentialEncryptionKey, "", adminPassword, adminSigningKey,
        queueStream, queueGroup, queueBatchSize, queueLeaseSeconds, 2, 8, 32, 4);
  }

  ProductionConfigPreflight(StorageProperties storage, Path backupDirectory,
      String credentialEncryptionKey, String adminPassword, String adminSigningKey,
      String queueStream, String queueGroup, int queueBatchSize, int queueLeaseSeconds,
      int perUserConcurrency, int perNodeConcurrency, int platformConcurrency, int workerConcurrency) {
    this(storage, backupDirectory, credentialEncryptionKey, "", adminPassword, adminSigningKey,
        queueStream, queueGroup, queueBatchSize, queueLeaseSeconds, perUserConcurrency, perNodeConcurrency, platformConcurrency, workerConcurrency);
  }

  ProductionConfigPreflight(StorageProperties storage, Path backupDirectory,
      String credentialEncryptionKey, String previousCredentialKeys, String adminPassword, String adminSigningKey,
      String queueStream, String queueGroup, int queueBatchSize, int queueLeaseSeconds,
      int perUserConcurrency, int perNodeConcurrency, int platformConcurrency, int workerConcurrency) {
    this.storage = storage;
    this.backupDirectory = backupDirectory;
    this.credentialEncryptionKey = credentialEncryptionKey;
    this.previousCredentialKeys = previousCredentialKeys;
    this.adminPassword = adminPassword;
    this.adminSigningKey = adminSigningKey;
    this.queueStream = queueStream;
    this.queueGroup = queueGroup;
    this.queueBatchSize = queueBatchSize;
    this.queueLeaseSeconds = queueLeaseSeconds;
    this.perUserConcurrency = perUserConcurrency;
    this.perNodeConcurrency = perNodeConcurrency;
    this.platformConcurrency = platformConcurrency;
    this.workerConcurrency = workerConcurrency;
  }

  Map<String, Object> snapshot(JdbcTemplate jdbc) {
    List<Map<String, Object>> checks = new ArrayList<>();
    checks.add(storageCheck());
    checks.add(credentialCheck());
    checks.add(adminSecretCheck());
    checks.add(queueCheck());
    checks.add(backupCheck());
    checks.add(modelCheck(jdbc));

    boolean critical = checks.stream().anyMatch(c -> "critical".equals(c.get("status")));
    boolean warning = checks.stream().anyMatch(c -> "warning".equals(c.get("status")));
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("checkedAt", OffsetDateTime.now(ZONE));
    result.put("readOnly", true);
    result.put("status", critical ? "critical" : warning ? "warning" : "healthy");
    result.put("checks", checks);
    result.put("message", critical ? "存在阻断商用的配置缺口。" : warning ? "配置可运行，但仍有上线前需确认项。" : "当前预检项均已满足。 ");
    return result;
  }

  private Map<String, Object> storageCheck() {
    String backend = value(storage.backend());
    boolean s3 = "s3".equalsIgnoreCase(backend) || "s3-compatible".equalsIgnoreCase(backend);
    boolean complete = !blank(storage.bucket()) && !blank(storage.endpoint()) && !blank(storage.accessKey()) && !blank(storage.secretKey());
    String status = s3 && complete && validHttpEndpoint(storage.endpoint()) ? "healthy" : "critical";
    String detail = "local".equalsIgnoreCase(backend)
        ? "当前使用本地对象存储，生产环境要求切换到 S3 或 S3-compatible。"
        : complete ? (validHttpEndpoint(storage.endpoint()) ? "对象存储后端、桶、端点和凭据均已配置。" : "对象存储端点不是有效的 HTTP(S) 地址。")
        : "生产对象存储需要同时配置 bucket、endpoint、access key 和 secret key。";
    return check("object_storage", "生产对象存储", status, detail, "配置 S3/S3-compatible 后端并通过真实联调验收。", Map.of("backend", backend, "bucketConfigured", !blank(storage.bucket()), "endpointConfigured", !blank(storage.endpoint()), "credentialsConfigured", !blank(storage.accessKey()) && !blank(storage.secretKey())));
  }

  private Map<String, Object> credentialCheck() {
    boolean valid = false;
    try { new CredentialCipher(credentialEncryptionKey, previousCredentialKeys).validateConfiguration(); valid = true; }
    catch (RuntimeException ignored) { }
    int previousKeyCount = blank(previousCredentialKeys) ? 0 : previousCredentialKeys.split(",", -1).length;
    String detail = valid ? "已配置有效的 AES-256 凭据密钥环。" : "凭据加密密钥缺失、格式无效或密钥环存在重复项。";
    return check("credential_encryption", "凭据加密密钥", valid ? "healthy" : "critical", detail, "通过 Secret 管理注入 ADMIN_CREDENTIAL_ENCRYPTION_KEY；轮换期间可配置 ADMIN_CREDENTIAL_ENCRYPTION_KEY_PREVIOUS。", Map.of("configured", !blank(credentialEncryptionKey), "formatValid", valid, "previousKeyCount", previousKeyCount));
  }

  private Map<String, Object> adminSecretCheck() {
    boolean passwordOk = !blank(adminPassword) && !"ChangeMe2099!".equals(adminPassword);
    boolean signingOk = !blank(adminSigningKey) && !"dev-only-change-this-key".equals(adminSigningKey);
    String status = passwordOk && signingOk ? "healthy" : "critical";
    return check("admin_secrets", "管理端密钥", status, status.equals("healthy") ? "管理端口令和签名密钥已显式配置。" : "仍使用默认管理端口令或开发签名密钥。", "通过 Secret 管理注入 ADMIN_PASSWORD 和 ADMIN_SIGNING_KEY。", Map.of("passwordConfigured", passwordOk, "signingKeyConfigured", signingOk));
  }

  private Map<String, Object> queueCheck() {
    boolean queueShape = !blank(queueStream) && !blank(queueGroup)
        && queueBatchSize >= 1 && queueBatchSize <= 100
        && queueLeaseSeconds >= 1 && queueLeaseSeconds <= 3600;
    boolean capacityShape = perUserConcurrency >= 1 && perUserConcurrency <= 10000
        && perNodeConcurrency >= 1 && perNodeConcurrency <= 256
        && platformConcurrency >= perNodeConcurrency && platformConcurrency <= 10000
        && workerConcurrency >= 1 && workerConcurrency <= 16;
    boolean valid = queueShape && capacityShape;
    String detail = valid
        ? "队列参数和容量上限均在允许范围。"
        : !queueShape
            ? "队列名称/消费组为空或批量大小、租约超出安全范围。"
            : "用户、节点、平台或 Worker 并发上限不在安全范围，或平台上限小于节点上限。";
    String remediation = valid
        ? "上线前按压测结果确认 QUEUE_WORKER_CONCURRENCY 与三级并发上限。"
        : "确认 QUEUE_STREAM、QUEUE_GROUP、QUEUE_BATCH_SIZE、QUEUE_LEASE_SECONDS、CONCURRENCY_PER_USER、CONCURRENCY_PER_NODE、CONCURRENCY_PLATFORM 和 QUEUE_WORKER_CONCURRENCY。";
    return check("queue", "任务队列与容量配置", valid ? "healthy" : "critical", detail, remediation,
        Map.of("streamConfigured", !blank(queueStream), "groupConfigured", !blank(queueGroup),
            "batchSize", queueBatchSize, "leaseSeconds", queueLeaseSeconds,
            "perUserConcurrency", perUserConcurrency, "perNodeConcurrency", perNodeConcurrency,
            "platformConcurrency", platformConcurrency, "workerConcurrency", workerConcurrency));
  }

  private Map<String, Object> backupCheck() {
    boolean exists = backupDirectory != null && Files.isDirectory(backupDirectory);
    boolean readable = exists && Files.isReadable(backupDirectory);
    String status = readable ? "healthy" : "warning";
    return check("postgres_backup", "PostgreSQL 备份目录", status, readable ? "备份目录存在且可读；该预检不等同于恢复演练。" : "备份目录不存在或不可读。", "配置 BACKUP_DIR，并完成备份、异地副本和恢复演练验收。", Map.of("directory", backupDirectory == null ? "" : backupDirectory.toString(), "exists", exists, "readable", readable));
  }

  private Map<String, Object> modelCheck(JdbcTemplate jdbc) {
    try {
      Number enabled = jdbc.queryForObject("select count(*) from model_endpoints where enabled", Number.class);
      Number missingCredential = jdbc.queryForObject("""
          select count(*) from model_endpoints e
          left join provider_credentials c on c.id=e.credential_id
          where e.enabled and e.protocol in ('openai_images','xai_images')
            and (e.credential_id is null or c.id is null or c.status <> 'active')
          """, Number.class);
      Number unsupportedProtocol = jdbc.queryForObject("select count(*) from model_endpoints where enabled and protocol not in ('openai_images','xai_images')", Number.class);
      long count = numberValue(enabled);
      long missing = numberValue(missingCredential);
      long unsupported = numberValue(unsupportedProtocol);
      long undecryptable = 0L;
      CredentialCipher cipher = new CredentialCipher(credentialEncryptionKey, previousCredentialKeys);
      for (Map<String, Object> row : jdbc.queryForList("""
          select c.encrypted_secret
          from model_endpoints e
          left join provider_credentials c on c.id=e.credential_id and c.status='active'
          where e.enabled and e.protocol in ('openai_images','xai_images')
          """)) {
        Object encryptedSecret = row.get("encrypted_secret");
        if (!(encryptedSecret instanceof String secret) || secret.isBlank()) {
          undecryptable++;
          continue;
        }
        try { cipher.decrypt(secret); }
        catch (RuntimeException failure) { undecryptable++; }
      }
      String status = count == 0 || missing > 0 || unsupported > 0 || undecryptable > 0 ? "critical" : "healthy";
      String detail = count == 0 ? "没有启用的模型节点。"
          : unsupported > 0 ? "存在启用但尚未实现适配器的图片协议节点，任务必然失败。"
          : missing > 0 ? "存在启用的图片节点缺少有效的 active 凭据。"
          : undecryptable > 0 ? "存在启用节点的凭据无法用当前密钥环解密，任务会在调用前失败。"
          : "启用模型节点均具备已实现协议、active 凭据和可解密密文。";
      String remediation = unsupported > 0
          ? "停用或改用 OpenAI Images API / xAI Imagine API；自定义适配器完成真实契约验收后再单独接入。"
          : missing > 0 || undecryptable > 0
              ? "重新配置受影响节点凭据，或在保留旧密钥期间正确配置 ADMIN_CREDENTIAL_ENCRYPTION_KEY_PREVIOUS 后再重试。"
              : "在模型配置中补齐主备节点和凭据，并单独完成真实上游验收。";
      return check("model_endpoints", "模型节点配置", status, detail, remediation,
          Map.of("enabledEndpoints", count, "missingCredentials", missing,
              "unsupportedProtocols", unsupported, "undecryptableCredentials", undecryptable));
    } catch (RuntimeException ex) {
      return check("model_endpoints", "模型节点配置", "warning", "暂时无法读取模型节点元数据。", "确认数据库可用后刷新预检。", Map.of("queryAvailable", false));
    }
  }

  private static long numberValue(Number value) { return value == null ? 0L : value.longValue(); }

  private static Map<String, Object> check(String code, String name, String status, String detail, String remediation, Map<String, Object> evidence) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("code", code); row.put("name", name); row.put("status", status); row.put("detail", detail); row.put("remediation", remediation); row.put("evidence", evidence);
    return row;
  }

  private static boolean validHttpEndpoint(String endpoint) {
    try { URI uri = URI.create(value(endpoint)); return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null; }
    catch (RuntimeException ex) { return false; }
  }
  private static String value(String value) { return value == null ? "" : value.trim(); }
  private static boolean blank(String value) { return value(value).isEmpty(); }
}
