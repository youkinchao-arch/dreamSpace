package com.dreamspace.shared.storage;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProductionConfigurationGuardTest {
  private static final String KEY = "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=";

  @Test void acceptsExplicitProductionConfiguration() {
    assertDoesNotThrow(() -> ProductionConfigurationGuard.validate("s3", "strong-password", "strong-signing-key", KEY));
  }

  @Test void acceptsCompleteExplicitProductionStorageConfiguration() {
    assertDoesNotThrow(() -> ProductionConfigurationGuard.validate("s3-compatible", "bucket", "https://objects.example", "access", "secret", "strong-password", "strong-signing-key", KEY));
  }

  @Test void rejectsLocalStorageAndDevelopmentDefaults() {
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> ProductionConfigurationGuard.validate("local", "ChangeMe2099!", "dev-only-change-this-key", ""));
    assertEquals("Production object storage must use an S3-compatible backend", error.getMessage());
  }

  @Test void rejectsIncompleteProductionStorageConfiguration() {
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> ProductionConfigurationGuard.validate("s3", "bucket", "", "access", "secret", "strong-password", "strong-signing-key", KEY));
    assertEquals("Production S3 object storage bucket, endpoint, and credentials are required", error.getMessage());
  }

  @Test void rejectsInvalidOrDuplicatePreviousCredentialKeys() {
    IllegalStateException invalid = assertThrows(IllegalStateException.class,
        () -> ProductionConfigurationGuard.validate("s3-compatible", "strong-password", "strong-signing-key", KEY, "bad"));
    assertEquals("Production credential encryption keyring must contain distinct base64 AES-256 keys", invalid.getMessage());
    IllegalStateException duplicate = assertThrows(IllegalStateException.class,
        () -> ProductionConfigurationGuard.validate("s3-compatible", "strong-password", "strong-signing-key", KEY, KEY));
    assertEquals("Production credential encryption keyring must contain distinct base64 AES-256 keys", duplicate.getMessage());
  }

  @Test void rejectsInvalidProductionStorageEndpoint() {
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> ProductionConfigurationGuard.validate("s3", "bucket", "not-an-url", "access", "secret", "strong-password", "strong-signing-key", KEY));
    assertEquals("Production S3 object storage endpoint must include a valid HTTP(S) host", error.getMessage());
  }

  @Test void rejectsInvalidEncryptionKey() {
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> ProductionConfigurationGuard.validate("s3-compatible", "strong-password", "strong-signing-key", "bad"));
    assertEquals("Production credential encryption keyring must contain distinct base64 AES-256 keys", error.getMessage());
  }
}
