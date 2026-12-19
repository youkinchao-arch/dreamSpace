package com.dreamspace.shared.storage;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/** Read-only, credential-safe diagnostics for object storage configuration and connectivity. */
public final class StorageDiagnostics {
  private static final String PROBE_KEY = "__dreamspace_healthcheck__/read-only-probe";
  private final StorageProperties properties;
  private final ObjectStorage storage;
  private final boolean enabled;

  public StorageDiagnostics(StorageProperties properties, ObjectStorage storage) {
    this(properties, storage, true);
  }

  /** Compatibility mode for controller unit tests that intentionally omit Spring storage beans. */
  public StorageDiagnostics(StorageProperties properties, ObjectStorage storage, boolean enabled) {
    this.properties = properties;
    this.storage = storage;
    this.enabled = enabled;
  }

  public Map<String, Object> snapshot(boolean probe) {
    if (!enabled) {
      return new LinkedHashMap<>(Map.of("backend", "local", "configStatus", "not_configured", "status", "healthy",
          "probeStatus", "not_available", "probeRequested", probe, "credentialsConfigured", false,
          "message", "运行于测试或未配置对象存储客户端"));
    }
    String backend = normalized(properties == null ? null : properties.backend(), "local");
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("backend", backend);
    result.put("probeRequested", probe);
    if ("local".equalsIgnoreCase(backend)) {
      Path root;
      try {
        root = Paths.get(normalized(properties == null ? null : properties.root(), ".runtime/objects"))
            .toAbsolutePath().normalize();
      } catch (RuntimeException e) {
        result.put("root", "");
        result.put("configStatus", "invalid");
        result.put("credentialsConfigured", false);
        result.put("probeStatus", probe ? "failed" : "not_requested");
        result.put("status", "critical");
        result.put("rootExists", false);
        result.put("rootReadable", false);
        result.put("rootWritable", false);
        result.put("message", "本地对象存储目录配置无效");
        return result;
      }
      boolean exists = Files.exists(root);
      boolean readable = Files.isDirectory(root) && Files.isReadable(root);
      boolean writable = Files.isDirectory(root) && Files.isWritable(root);
      result.put("root", root.toString());
      result.put("configStatus", "configured");
      result.put("credentialsConfigured", false);
      result.put("probeStatus", probe ? (readable && writable ? "healthy" : "critical") : "not_requested");
      result.put("status", readable && writable ? "healthy" : "critical");
      result.put("rootExists", exists);
      result.put("rootReadable", readable);
      result.put("rootWritable", writable);
      result.put("message", readable && writable ? "本地对象存储目录可读写" : "本地对象存储目录不可读写");
      return result;
    }

    boolean bucket = !blank(properties == null ? null : properties.bucket());
    boolean accessKey = !blank(properties == null ? null : properties.accessKey());
    boolean secretKey = !blank(properties == null ? null : properties.secretKey());
    String endpoint = properties == null ? "" : trim(properties.endpoint());
    boolean endpointValid = endpointValid(endpoint);
    result.put("bucket", bucket ? properties.bucket().trim() : "");
    result.put("endpointHost", endpointHost(endpoint));
    result.put("credentialsConfigured", accessKey && secretKey);
    result.put("configStatus", bucket && accessKey && secretKey && endpointValid ? "complete" : "incomplete");
    if (!(bucket && accessKey && secretKey && endpointValid)) {
      result.put("status", "critical");
      result.put("probeStatus", "not_run");
      result.put("message", "S3 对象存储配置不完整");
      return result;
    }
    if (!probe) {
      result.put("status", "unknown");
      result.put("probeStatus", "not_requested");
      result.put("message", "已配置，等待显式只读探测");
      return result;
    }
    if (storage == null) {
      result.put("status", "critical");
      result.put("probeStatus", "failed");
      result.put("message", "对象存储客户端不可用");
      return result;
    }
    try {
      // exists() performs only a HEAD request for S3; this key is never written or deleted.
      storage.exists(PROBE_KEY);
      result.put("status", "healthy");
      result.put("probeStatus", "healthy");
      result.put("message", "对象存储只读探测成功");
    } catch (Exception e) {
      result.put("status", "critical");
      result.put("probeStatus", "failed");
      result.put("message", "对象存储只读探测失败");
    }
    return result;
  }

  private static String endpointHost(String endpoint) {
    if (blank(endpoint)) return "";
    try { return URI.create(endpoint).getHost() == null ? "" : URI.create(endpoint).getHost(); }
    catch (RuntimeException e) { return ""; }
  }

  private static boolean endpointValid(String endpoint) {
    if (blank(endpoint)) return false;
    try {
      URI uri = URI.create(endpoint);
      return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
          && uri.getHost() != null;
    } catch (RuntimeException e) { return false; }
  }

  private static String normalized(String value, String fallback) { return blank(value) ? fallback : value.trim(); }
  private static String trim(String value) { return value == null ? "" : value.trim(); }
  private static boolean blank(String value) { return trim(value).isEmpty(); }
}
