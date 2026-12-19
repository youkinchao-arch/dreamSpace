package com.dreamspace.shared.security;

import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CredentialCipherTest {
  private String key() {
    byte[] key = new byte[32]; new SecureRandom().nextBytes(key);
    return Base64.getEncoder().encodeToString(key);
  }

  @Test void roundTripAndRandomNonce() {
    var cipher = new CredentialCipher(key());
    String a = cipher.encrypt("test-only-api-secret"), b = cipher.encrypt("test-only-api-secret");
    assertNotEquals(a, b);
    assertFalse(a.contains("test-only-api-secret"));
    assertEquals("test-only-api-secret", cipher.decrypt(a));
    assertEquals("test-only-api-secret", cipher.decrypt(b));
  }

  @Test void wrongKeyAndTamperedContentAreRejected() {
    var cipher = new CredentialCipher(key());
    String encoded = cipher.encrypt("test-only-secret");
    assertThrows(IllegalStateException.class, () -> new CredentialCipher(key()).decrypt(encoded));
    String[] parts = encoded.split(":");
    byte[] bytes = Base64.getDecoder().decode(parts[2]); bytes[0] ^= 1;
    String tampered = parts[0] + ":" + parts[1] + ":" + Base64.getEncoder().encodeToString(bytes);
    assertThrows(IllegalStateException.class, () -> cipher.decrypt(tampered));
  }

  @Test void plaintextAndLegacyEnvelopesNeverFallbackToApiKey() {
    var cipher = new CredentialCipher(key());
    for (String value : new String[]{"test-only-plaintext", "bad:old-envelope", "v1:bad:bad", "v2:bad:bad", ""}) {
      var exception = assertThrows(IllegalStateException.class, () -> cipher.decrypt(value));
      assertNull(exception.getCause());
    }
  }

  @Test void rotationReadsLegacyV1AndWritesV2WithActiveKey() {
    String oldKey = key();
    String activeKey = key();
    String oldEnvelope = new CredentialCipher(oldKey).encrypt("test-only-rotated-secret");

    var rotatingCipher = new CredentialCipher(activeKey, oldKey);
    assertEquals("test-only-rotated-secret", rotatingCipher.decrypt(oldEnvelope));
    String newEnvelope = rotatingCipher.encrypt("test-only-new-secret");
    assertTrue(newEnvelope.startsWith("v2:"));
    assertEquals("test-only-new-secret", rotatingCipher.decrypt(newEnvelope));
  }

  @Test void reencryptedCredentialSurvivesRemovalOfPreviousKey() {
    String oldKey = key();
    String activeKey = key();
    String oldEnvelope = new CredentialCipher(oldKey).encrypt("test-only-reencrypted-secret");
    var rotatingCipher = new CredentialCipher(activeKey, oldKey);

    String reencrypted = rotatingCipher.reencrypt(oldEnvelope);
    assertTrue(reencrypted.startsWith("v2:"));
    assertEquals("test-only-reencrypted-secret", new CredentialCipher(activeKey).decrypt(reencrypted));
  }

  @Test void invalidOrDuplicatePreviousKeysFailClosedWithoutLeakingValues() {
    String activeKey = key();
    for (String previous : new String[]{"not-base64", activeKey}) {
      var cipher = new CredentialCipher(activeKey, previous);
      IllegalStateException error = assertThrows(IllegalStateException.class, cipher::validateConfiguration);
      assertFalse(error.getMessage().contains(previous));
      assertThrows(IllegalStateException.class, () -> cipher.encrypt("test-only-secret"));
    }
    IllegalArgumentException malformed = assertThrows(IllegalArgumentException.class,
        () -> new CredentialCipher(activeKey, key() + ","));
    assertFalse(malformed.getMessage().contains(activeKey));
  }

  @Test void v2UnknownKeyIdIsRejected() {
    String activeKey = key();
    String previousKey = key();
    String envelope = new CredentialCipher(activeKey, previousKey).encrypt("test-only-secret");
    String unknownKeyEnvelope = envelope.replaceFirst("^v2:[0-9a-f]{16}:", "v2:0000000000000000:");
    assertThrows(IllegalStateException.class, () -> new CredentialCipher(activeKey, previousKey).decrypt(unknownKeyEnvelope));
  }

  @Test void missingOrWeakDeploymentKeyFailsClosed() {
    for (String key : new String[]{"", "dev-credential-key-32-bytes-long!!", Base64.getEncoder().encodeToString(new byte[16])}) {
      var cipher = new CredentialCipher(key);
      assertThrows(IllegalStateException.class, () -> cipher.encrypt("test-only-secret"));
    }
  }
}
