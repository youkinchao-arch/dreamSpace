package com.dreamspace.admin.models;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static com.dreamspace.admin.models.ModelConfigurationValidation.*;

class ModelConfigurationValidationTest {
  @Test void validValuesAndDefaultsAreNormalized() {
    assertEquals("IMAGE_DEFAULT", code(" IMAGE_DEFAULT ", "模型编码"));
    assertEquals("https://api.example.invalid/v1", baseUrl("https://api.example.invalid/v1/"));
    assertEquals(30000, timeout(null));
    assertEquals(1, retries(null));
    assertNull(apiKey("  "));
    assertEquals("test-key", apiKey(" test-key "));
  }

  @ParameterizedTest @ValueSource(strings = {"file:///etc/passwd", "not-a-url", "ftp://example.invalid/v1",
      "https://example.invalid:0/v1", "https://example.invalid:99999/v1"})
  void malformedOrCredentialBearingUrlsAreRejectedWithoutEcho(String value) {
    var failure = assertThrows(ResponseStatusException.class, () -> baseUrl(value));
    assertEquals(400, failure.getStatusCode().value());
    assertFalse(failure.getMessage().contains("secret"));
    assertNull(failure.getCause());
  }

  @ParameterizedTest @ValueSource(strings = {"", "A B", "../default", "A?secret", "A\nB"})
  void invalidCodesRejected(String value) { assertThrows(ResponseStatusException.class, () -> code(value, "模型编码")); }

  @Test void protocolRoleAndNumberBoundsAreChecked() {
    assertEquals("openai_images", protocol("openai_images"));
    assertEquals("xai_images", protocol("xai_images"));
    assertThrows(ResponseStatusException.class, () -> protocol("openai_responses"));
    assertThrows(ResponseStatusException.class, () -> protocol(null));
    assertThrows(ResponseStatusException.class, () -> role("weighted"));
    assertThrows(ResponseStatusException.class, () -> timeout(999));
    assertThrows(ResponseStatusException.class, () -> timeout(300001));
    assertThrows(ResponseStatusException.class, () -> retries(-1));
    assertThrows(ResponseStatusException.class, () -> retries(6));
    assertEquals(1000, timeout(1000));
    assertEquals(300000, timeout(300000));
    assertEquals(0, retries(0));
    assertEquals(5, retries(5));
  }

  @Test void secretsAreNotPrintedByRequestRecords() {
    var node = new ModelAdminController.NodeRequest("primary", "openai_images", "https://example.invalid/v1", "private-key", 1000, 0);
    var endpoint = new ModelAdminController.EndpointRequest("DEFAULT", "primary", "primary", "openai_images",
        "https://example.invalid/v1", "private-key", 1000, 0);
    assertFalse(node.toString().contains("private-key"));
    assertFalse(endpoint.toString().contains("private-key"));
    var failure = assertThrows(ResponseStatusException.class, () -> apiKey("private-key\n"));
    assertFalse(failure.getMessage().contains("private-key"));
  }
}
