package com.dreamspace.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** AES-256-GCM envelope. Deployment keys are supplied separately from the database. */
public final class CredentialCipher {
  private static final String V1_PREFIX = "v1:";
  private static final String V2_PREFIX = "v2:";
  private final String activeKey;
  private final List<String> previousKeys;

  /** Backwards-compatible single-key constructor. */
  public CredentialCipher(String base64Key) { this(base64Key, ""); }

  /**
   * The previous-key setting is a comma-separated list of Base64 AES-256 keys.
   * They are read-only decryption keys; encryption always uses the active key.
   */
  public CredentialCipher(String activeKey, String previousKeysCsv) {
    this.activeKey = activeKey == null ? "" : activeKey.trim();
    this.previousKeys = parseConfiguredPreviousKeys(previousKeysCsv);
  }

  public String encrypt(String plain) {
    if (plain == null || plain.isBlank()) throw new IllegalArgumentException("API Key is required");
    try {
      List<Key> keys = keyring();
      Key active = keys.get(0);
      byte[] nonce = new byte[12];
      new SecureRandom().nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, active.secretKey(), new GCMParameterSpec(128, nonce));
      String encodedNonce = Base64.getEncoder().encodeToString(nonce);
      String ciphertext = Base64.getEncoder().encodeToString(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
      // Keep the historical envelope while running a single-key configuration.
      // During rotation, include a non-secret key fingerprint so mixed keyrings
      // can select the correct key without trying every retained key.
      return previousKeys.isEmpty()
          ? V1_PREFIX + encodedNonce + ":" + ciphertext
          : V2_PREFIX + active.id() + ":" + encodedNonce + ":" + ciphertext;
    } catch (Exception failure) {
      throw new IllegalStateException("Credential encryption unavailable; check deployment key configuration");
    }
  }

  public String decrypt(String envelope) {
    try {
      if (envelope == null) throw new IllegalArgumentException();
      List<Key> keys = keyring();
      if (envelope.startsWith(V1_PREFIX)) {
        String[] pieces = envelope.split(":", -1);
        if (pieces.length != 3) throw new IllegalArgumentException();
        byte[] nonce = decodeNonce(pieces[1]);
        byte[] ciphertext = Base64.getDecoder().decode(pieces[2]);
        for (Key candidate : keys) {
          try { return decrypt(candidate, nonce, ciphertext); }
          catch (Exception ignored) { /* Try the next configured decryption key. */ }
        }
        throw new IllegalArgumentException();
      }
      if (envelope.startsWith(V2_PREFIX)) {
        String[] pieces = envelope.split(":", -1);
        if (pieces.length != 4 || !pieces[1].matches("[0-9a-f]{16}")) throw new IllegalArgumentException();
        Key candidate = keys.stream().filter(key -> key.id().equals(pieces[1])).findFirst()
            .orElseThrow(IllegalArgumentException::new);
        return decrypt(candidate, decodeNonce(pieces[2]), Base64.getDecoder().decode(pieces[3]));
      }
      throw new IllegalArgumentException();
    } catch (Exception failure) {
      // Plaintext and unknown/legacy envelopes must never fall back to an API key.
      throw new IllegalStateException("Credential decryption failed; reconfigure the endpoint credential");
    }
  }

  /** Re-encrypt an existing envelope using the currently active key. */
  public String reencrypt(String envelope) { return encrypt(decrypt(envelope)); }

  /** Validate key material and uniqueness without exposing any secret values. */
  public void validateConfiguration() {
    try { keyring(); }
    catch (Exception failure) {
      throw new IllegalStateException("Credential encryption key configuration is invalid");
    }
  }

  private List<Key> keyring() throws Exception {
    List<Key> keys = new ArrayList<>();
    keys.add(parseKey(activeKey));
    for (String configured : previousKeys) keys.add(parseKey(configured));
    long distinct = keys.stream().map(Key::id).distinct().count();
    if (distinct != keys.size()) throw new IllegalStateException();
    return keys;
  }

  private static List<String> parseConfiguredPreviousKeys(String csv) {
    if (csv == null || csv.isBlank()) return List.of();
    List<String> values = new ArrayList<>();
    for (String item : csv.split(",", -1)) {
      String key = item.trim();
      if (key.isEmpty()) throw new IllegalArgumentException("Previous credential key configuration is invalid");
      values.add(key);
    }
    return List.copyOf(values);
  }

  private static Key parseKey(String base64) throws Exception {
    if (base64 == null || base64.isBlank()) throw new IllegalArgumentException();
    byte[] decoded = Base64.getDecoder().decode(base64);
    if (decoded.length != 32) throw new IllegalArgumentException();
    String id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(decoded), 0, 8);
    return new Key(id, decoded);
  }

  private static byte[] decodeNonce(String encoded) {
    byte[] nonce = Base64.getDecoder().decode(encoded);
    if (nonce.length != 12) throw new IllegalArgumentException();
    return nonce;
  }

  private static String decrypt(Key key, byte[] nonce, byte[] ciphertext) throws Exception {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key.secretKey(), new GCMParameterSpec(128, nonce));
    return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
  }

  private record Key(String id, byte[] bytes) {
    SecretKeySpec secretKey() { return new SecretKeySpec(bytes, "AES"); }
  }
}
