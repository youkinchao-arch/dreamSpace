package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.dreamspace.shared.storage.StorageProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

class ProductionConfigPreflightTest {
  @TempDir Path temp;

  @Test void developmentDefaultsAreReadOnlyAndCritical() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Number.class))).thenReturn(0L);
    var preflight = new ProductionConfigPreflight(
        new StorageProperties("local", temp.resolve("objects").toString(), "dreamspace", ""),
        temp.resolve("missing"), "", "ChangeMe2099!", "dev-only-change-this-key",
        "dreamspace:generation:tasks", "generation-workers", 10, 60);

    Map<String, Object> result = preflight.snapshot(jdbc);

    assertEquals(true, result.get("readOnly"));
    assertEquals("critical", result.get("status"));
    assertEquals(6, ((java.util.List<?>) result.get("checks")).size());
    String serialized = result.toString();
    assertFalse(serialized.contains("ChangeMe2099!"));
    assertFalse(serialized.contains("dev-only-change-this-key"));
  }

  @Test void previousKeyringIsValidatedWithoutExposingSecretValues() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Number.class))).thenReturn(1L).thenReturn(0L);
    String key = Base64.getEncoder().encodeToString(new byte[32]);
    String invalidPrevious = "secret-previous-key-value";
    var preflight = new ProductionConfigPreflight(
        new StorageProperties("s3-compatible", ".runtime/objects", "dreamspace", "https://objects.example.com", "access", "secret", "us-east-1", true, 5, 30),
        temp, key, invalidPrevious, "secure-admin-password", "secure-signing-key",
        "dreamspace:generation:tasks", "generation-workers", 10, 60, 2, 8, 32, 4);

    Map<String, Object> result = preflight.snapshot(jdbc);
    Map<?, ?> credential = ((java.util.List<Map<?, ?>>) result.get("checks")).stream()
        .filter(row -> "credential_encryption".equals(row.get("code"))).findFirst().orElseThrow();

    assertEquals("critical", credential.get("status"));
    assertEquals(1, ((Map<?, ?>) credential.get("evidence")).get("previousKeyCount"));
    assertFalse(result.toString().contains(invalidPrevious));
  }

  @Test void invalidCapacityConfigurationIsCriticalAndExposesOnlySafeLimits() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Number.class))).thenReturn(1L).thenReturn(0L);
    var preflight = new ProductionConfigPreflight(
        new StorageProperties("s3-compatible", ".runtime/objects", "dreamspace", "https://objects.example.com", "access", "secret", "us-east-1", true, 5, 30),
        temp, Base64.getEncoder().encodeToString(new byte[32]), "secure-admin-password", "secure-signing-key",
        "dreamspace:generation:tasks", "generation-workers", 10, 60,
        2, 8, 4, 0);

    Map<String, Object> result = preflight.snapshot(jdbc);
    Map<?, ?> queue = ((java.util.List<Map<?, ?>>) result.get("checks")).stream()
        .filter(row -> "queue".equals(row.get("code"))).findFirst().orElseThrow();

    assertEquals("critical", result.get("status"));
    assertEquals("critical", queue.get("status"));
    assertTrue(queue.toString().contains("workerConcurrency=0"));
  }


  @Test void enabledUnsupportedProtocolIsCriticalBeforeRelease() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Number.class))).thenReturn(1L).thenReturn(0L).thenReturn(1L);
    var preflight = new ProductionConfigPreflight(
        new StorageProperties("s3-compatible", ".runtime/objects", "dreamspace", "https://objects.example.com", "access", "secret", "us-east-1", true, 5, 30),
        temp, Base64.getEncoder().encodeToString(new byte[32]), "secure-admin-password", "secure-signing-key",
        "dreamspace:generation:tasks", "generation-workers", 10, 60);

    Map<String, Object> result = preflight.snapshot(jdbc);
    Map<?, ?> model = ((java.util.List<Map<?, ?>>) result.get("checks")).stream()
        .filter(row -> "model_endpoints".equals(row.get("code"))).findFirst().orElseThrow();

    assertEquals("critical", result.get("status"));
    assertEquals("critical", model.get("status"));
    assertEquals(1L, ((Map<?, ?>) model.get("evidence")).get("unsupportedProtocols"));
    assertTrue(model.get("detail").toString().contains("尚未实现适配器"));
  }

  @Test void enabledCredentialWithUnreadableCiphertextIsCritical() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Number.class)))
        .thenReturn(1L)
        .thenReturn(0L)
        .thenReturn(0L);
    when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.of("encrypted_secret", "v1:not-a-valid-envelope")));
    String key = Base64.getEncoder().encodeToString(new byte[32]);
    var preflight = new ProductionConfigPreflight(
        new StorageProperties("s3-compatible", ".runtime/objects", "dreamspace", "https://objects.example.com", "access", "secret", "us-east-1", true, 5, 30),
        temp, key, "secure-admin-password", "secure-signing-key",
        "dreamspace:generation:tasks", "generation-workers", 10, 60);

    Map<String, Object> result = preflight.snapshot(jdbc);
    Map<?, ?> model = ((List<Map<?, ?>>) result.get("checks")).stream()
        .filter(row -> "model_endpoints".equals(row.get("code"))).findFirst().orElseThrow();

    assertEquals("critical", result.get("status"));
    assertEquals("critical", model.get("status"));
    assertEquals(1L, ((Map<?, ?>) model.get("evidence")).get("undecryptableCredentials"));
    assertFalse(result.toString().contains("not-a-valid-envelope"));
  }

  @Test void completeConfigurationCanPassWithoutExternalProbe() throws Exception {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Number.class)))
        .thenReturn(2L)
        .thenReturn(0L)
        .thenReturn(0L);
    Path backup = Files.createDirectories(temp.resolve("backups"));
    String key = Base64.getEncoder().encodeToString(new byte[32]);
    String encrypted = new com.dreamspace.shared.security.CredentialCipher(key).encrypt("provider-secret");
    when(jdbc.queryForList(anyString())).thenReturn(List.of(
        Map.of("encrypted_secret", encrypted), Map.of("encrypted_secret", encrypted)));
    var preflight = new ProductionConfigPreflight(
        new StorageProperties("s3-compatible", ".runtime/objects", "dreamspace", "https://objects.example.com", "access", "secret", "us-east-1", true, 5, 30),
        backup, key, "secure-admin-password", "secure-signing-key",
        "dreamspace:generation:tasks", "generation-workers", 10, 60);

    Map<String, Object> result = preflight.snapshot(jdbc);

    assertEquals("healthy", result.get("status"));
    assertTrue(((java.util.List<?>) result.get("checks")).stream().allMatch(row -> "healthy".equals(((Map<?, ?>) row).get("status"))));
    assertFalse(result.toString().contains("provider-secret"));
    verify(jdbc, times(3)).queryForObject(anyString(), eq(Number.class));
  }
}
