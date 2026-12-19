package com.dreamspace.shared.storage;

import com.dreamspace.shared.security.CredentialCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Fails fast in production when development defaults or local-only storage are still configured. */
@Component
@Profile({"prod", "production"})
public final class ProductionConfigurationGuard {
  public ProductionConfigurationGuard(
      @Value("${dream-space.storage.backend:}") String storageBackend,
      @Value("${dream-space.storage.bucket:}") String bucket,
      @Value("${dream-space.storage.endpoint:}") String endpoint,
      @Value("${dream-space.storage.access-key:}") String accessKey,
      @Value("${dream-space.storage.secret-key:}") String secretKey,
      @Value("${dream-space.admin.password:}") String adminPassword,
      @Value("${dream-space.admin.signing-key:}") String signingKey,
      @Value("${dream-space.admin.credential-encryption-key:}") String credentialKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousCredentialKeys) {
    validate(storageBackend, bucket, endpoint, accessKey, secretKey, adminPassword, signingKey, credentialKey, previousCredentialKeys);
  }

  /** Compatibility overload retained for unit tests and callers that predate storage details. */
  static void validate(String storageBackend, String adminPassword, String signingKey, String credentialKey) {
    validate(storageBackend, adminPassword, signingKey, credentialKey, "");
  }

  static void validate(String storageBackend, String adminPassword, String signingKey, String credentialKey, String previousCredentialKeys) {
    if (!"s3".equalsIgnoreCase(trim(storageBackend)) && !"s3-compatible".equalsIgnoreCase(trim(storageBackend)))
      throw new IllegalStateException("Production object storage must use an S3-compatible backend");
    validateCommon(storageBackend, adminPassword, signingKey, credentialKey, previousCredentialKeys);
  }

  static void validate(String storageBackend, String bucket, String endpoint, String accessKey, String secretKey,
      String adminPassword, String signingKey, String credentialKey) {
    validate(storageBackend, bucket, endpoint, accessKey, secretKey, adminPassword, signingKey, credentialKey, "");
  }

  static void validate(String storageBackend, String bucket, String endpoint, String accessKey, String secretKey,
      String adminPassword, String signingKey, String credentialKey, String previousCredentialKeys) {
    if (!"s3".equalsIgnoreCase(trim(storageBackend)) && !"s3-compatible".equalsIgnoreCase(trim(storageBackend)))
      throw new IllegalStateException("Production object storage must use an S3-compatible backend");
    if (blank(bucket) || blank(endpoint) || blank(accessKey) || blank(secretKey))
      throw new IllegalStateException("Production S3 object storage bucket, endpoint, and credentials are required");
    try {
      java.net.URI uri = java.net.URI.create(endpoint.trim());
      if ((!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null)
        throw new IllegalArgumentException();
    } catch (RuntimeException e) {
      throw new IllegalStateException("Production S3 object storage endpoint must include a valid HTTP(S) host");
    }
    validateCommon(storageBackend, adminPassword, signingKey, credentialKey, previousCredentialKeys);
  }

  private static void validateCommon(String storageBackend, String adminPassword, String signingKey, String credentialKey, String previousCredentialKeys) {
    if (blank(adminPassword) || "ChangeMe2099!".equals(adminPassword))
      throw new IllegalStateException("Production admin password must be explicitly configured");
    if (blank(signingKey) || "dev-only-change-this-key".equals(signingKey))
      throw new IllegalStateException("Production admin signing key must be explicitly configured");
    if (blank(credentialKey)) throw new IllegalStateException("Production credential encryption key is required");
    try {
      new CredentialCipher(credentialKey, previousCredentialKeys).validateConfiguration();
    } catch (RuntimeException e) {
      throw new IllegalStateException("Production credential encryption keyring must contain distinct base64 AES-256 keys");
    }
  }

  private static String trim(String value) { return value == null ? "" : value.trim(); }
  private static boolean blank(String value) { return trim(value).isEmpty(); }
}
