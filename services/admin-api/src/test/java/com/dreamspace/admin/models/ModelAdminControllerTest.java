package com.dreamspace.admin.models;

import com.dreamspace.shared.security.CredentialCipher;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ModelAdminControllerTest {
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final UUID model = UUID.randomUUID(), provider = UUID.randomUUID(), credential = UUID.randomUUID(), endpoint = UUID.randomUUID();
  private final String key = Base64.getEncoder().encodeToString(new byte[32]);
  private final ModelAdminController controller = new ModelAdminController(jdbc, key);

  @BeforeEach void setup() {
    when(jdbc.queryForObject(contains("from model_archives"), eq(Boolean.class), eq(model))).thenReturn(false);
    when(jdbc.queryForObject(startsWith("select id from models"), eq(UUID.class), eq("DEFAULT"))).thenReturn(model);
    when(jdbc.queryForObject(startsWith("select provider_id from models"), eq(UUID.class), eq(model))).thenReturn(provider);
    when(jdbc.queryForObject(startsWith("insert into model_endpoints"), eq(UUID.class), any(Object[].class))).thenReturn(endpoint);
    when(jdbc.queryForList(contains("from model_endpoints"), eq(model), eq("primary"))).thenReturn(List.of(Map.of(
        "credential_id", credential, "base_url", "https://example.invalid/v1", "protocol", "openai_images",
        "provider_id", provider, "credential_status", "active")));
  }

  private ModelAdminController.EndpointRequest request(String url, String secret) {
    return new ModelAdminController.EndpointRequest("DEFAULT", "primary", "主节点", "openai_images", url, secret, 30000, 1);
  }

  @Test void newModelIsInsertedDisabledBeforeConfigurationSelectsIt() {
    UUID newProvider = UUID.randomUUID();
    UUID newModel = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select id from model_providers"), eq(UUID.class), eq("NEW_PROVIDER")))
        .thenReturn(newProvider);
    when(jdbc.queryForList(contains("select id,provider_id from models"), eq("NEW_MODEL")))
        .thenReturn(List.of());
    when(jdbc.queryForObject(startsWith("insert into models"), eq(UUID.class), any(Object[].class)))
        .thenReturn(newModel);

    controller.model(new ModelAdminController.ModelRequest("NEW_PROVIDER", "NEW_MODEL", "New model", "image-model"));

    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForObject(sql.capture(), eq(UUID.class), eq(newProvider), eq("NEW_MODEL"), eq("New model"), eq("image-model"));
    assertTrue(sql.getValue().contains("status"));
    assertTrue(sql.getValue().contains("'disabled'"));
  }

  @Test void archivedModelCannotReceiveNewEndpointOrCredentials() {
    when(jdbc.queryForObject(contains("from model_archives"), eq(Boolean.class), eq(model))).thenReturn(true);
    assertEquals(400, assertThrows(ResponseStatusException.class,
        () -> controller.endpoint(request("https://example.invalid","test-private-key"))).getStatusCode().value());
    verify(jdbc,never()).queryForObject(startsWith("insert into"),eq(UUID.class),any(Object[].class));
  }

  @Test void blankKeyRetainsExistingCredentialAndDoesNotReenableDisabledNode() {
    controller.endpoint(request("https://example.invalid/v1", ""));
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).queryForObject(startsWith("insert into model_endpoints"), eq(UUID.class), args.capture());
    assertEquals(credential, args.getValue()[1]);
    assertNull(args.getValue()[8], "null preserves the previous enabled state on conflict");
    assertNull(args.getValue()[9]);
    verify(jdbc, never()).queryForObject(startsWith("insert into provider_credentials"), eq(UUID.class), any(Object[].class));
  }

  @Test void changedAddressCannotReuseSavedKey() {
    assertEquals(400, assertThrows(ResponseStatusException.class,
        () -> controller.endpoint(request("https://other.invalid/v1", ""))).getStatusCode().value());
    verify(jdbc, never()).queryForObject(startsWith("insert into model_endpoints"), eq(UUID.class), any(Object[].class));
  }

  @Test void newNodeRequiresKey() {
    when(jdbc.queryForList(contains("from model_endpoints"), eq(model), eq("primary"))).thenReturn(List.of());
    assertEquals(400, assertThrows(ResponseStatusException.class,
        () -> controller.endpoint(request("https://example.invalid/v1", null))).getStatusCode().value());
  }

  @Test void keyRotationEncryptsInsteadOfStoringPlaintext() {
    UUID replacement = UUID.randomUUID();
    when(jdbc.queryForObject(startsWith("insert into provider_credentials"), eq(UUID.class), any(Object[].class))).thenReturn(replacement);
    controller.endpoint(request("https://example.invalid/v1", "test-private-key"));
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).queryForObject(startsWith("insert into provider_credentials"), eq(UUID.class), args.capture());
    String envelope = (String) args.getValue()[1];
    assertNotEquals("test-private-key", envelope);
    assertEquals("test-private-key", new CredentialCipher(key).decrypt(envelope));
    var endpointArgs = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).queryForObject(startsWith("insert into model_endpoints"), eq(UUID.class), endpointArgs.capture());
    assertEquals(replacement, endpointArgs.getValue()[1]);
  }

  @Test void missingEncryptionKeyFailsClosedWithSafeError() {
    var failure = assertThrows(ResponseStatusException.class,
        () -> new ModelAdminController(jdbc, "").endpoint(request("https://example.invalid/v1", "test-private-key")));
    assertEquals(503, failure.getStatusCode().value());
    assertFalse(failure.toString().contains("test-private-key"));
    verify(jdbc, never()).queryForObject(startsWith("insert into provider_credentials"), eq(UUID.class), any(Object[].class));
  }

  @Test void invalidBackupIsRejectedBeforeAnyWrites() {
    var primary = new ModelAdminController.NodeRequest("主节点", "openai_images", "https://example.invalid/v1", "test", 30000, 1);
    var backup = new ModelAdminController.NodeRequest("备用", "openai_images", "not-a-url", "test", 30000, 1);
    var request = new ModelAdminController.ConfigurationRequest(new ModelAdminController.ProviderRequest("test", "Test", "openai_images"),
        "Test", "test-image", false, false, primary, backup);
    assertThrows(ResponseStatusException.class, () -> controller.configuration("DEFAULT", request));
    verifyNoInteractions(jdbc);
  }

  @Test void missingEnabledFieldDoesNotSilentlyDisableNode() {
    assertEquals(400, assertThrows(ResponseStatusException.class,
        () -> controller.toggle(endpoint, new ModelAdminController.ToggleRequest(null))).getStatusCode().value());
    verifyNoInteractions(jdbc);
  }

  @Test void nonexistentNodeAndModelReturnNotFound() {
    assertEquals(404, assertThrows(ResponseStatusException.class,
        () -> controller.toggle(endpoint, new ModelAdminController.ToggleRequest(true))).getStatusCode().value());
    when(jdbc.queryForObject(startsWith("select id from models"), eq(UUID.class), eq("DEFAULT")))
        .thenThrow(new EmptyResultDataAccessException(1));
    assertEquals(404, assertThrows(ResponseStatusException.class,
        () -> controller.endpoint(request("https://example.invalid/v1", "test"))).getStatusCode().value());
  }

  @Test void listingDoesNotSelectSecretsOrFingerprints() {
    controller.list();
    var sql = ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForList(sql.capture());
    assertFalse(sql.getValue().contains("encrypted_secret"));
    assertFalse(sql.getValue().contains("fingerprint"));
    assertTrue(sql.getValue().contains("credential_configured"));
  }
}
