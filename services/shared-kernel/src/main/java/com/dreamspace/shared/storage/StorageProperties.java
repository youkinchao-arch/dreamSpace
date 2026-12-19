package com.dreamspace.shared.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "dream-space.storage")
public record StorageProperties(
    String backend,
    String root,
    String bucket,
    String endpoint,
    String accessKey,
    String secretKey,
    String region,
    boolean pathStyle,
    int connectTimeoutSeconds,
    int readTimeoutSeconds) {
  public StorageProperties(String backend, String root, String bucket, String endpoint) {
    this(backend, root, bucket, endpoint, "", "", "us-east-1", true, 5, 30);
  }

  @ConstructorBinding
  public StorageProperties {
    if (backend == null || backend.isBlank()) backend = "local";
    if (root == null || root.isBlank()) root = ".runtime/objects";
    if (bucket == null || bucket.isBlank()) bucket = "dreamspace";
    if (endpoint == null) endpoint = "";
    if (accessKey == null) accessKey = "";
    if (secretKey == null) secretKey = "";
    if (region == null || region.isBlank()) region = "us-east-1";
    if (connectTimeoutSeconds < 1) connectTimeoutSeconds = 5;
    if (readTimeoutSeconds < 1) readTimeoutSeconds = 30;
  }
}
