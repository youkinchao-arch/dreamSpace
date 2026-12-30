package com.dreamspace.admin.models;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class AiTagModelAdminControllerTest {
  private String key() { return Base64.getEncoder().encodeToString(new byte[32]); }

  @Test void rejectsStaleOrUnsupportedProbesAndDeactivationDuringAnalysis() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    var controller = new AiTagModelAdminController(jdbc, key(), "");
    when(jdbc.queryForMap(anyString(),eq(id))).thenReturn(Map.of("status","active","protocol","custom","version",2L));
    when(jdbc.queryForObject(contains("system_tag_analysis_settings"),eq(Boolean.class))).thenReturn(true);
    assertEquals(409, assertThrows(org.springframework.web.server.ResponseStatusException.class, () ->
        controller.testConfig(id,new AiTagModelAdminController.ProbeRequest(1L))).getStatusCode().value());
    assertEquals(400, assertThrows(org.springframework.web.server.ResponseStatusException.class, () ->
        controller.testConfig(id,new AiTagModelAdminController.ProbeRequest(2L))).getStatusCode().value());
    assertEquals(409, assertThrows(org.springframework.web.server.ResponseStatusException.class, () ->
        controller.toggleConfig(id,new AiTagModelAdminController.ToggleConfigRequest(false,2L),"admin")).getStatusCode().value());
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void storesEncryptedSecretAndReturnsOnlyConfiguredBoolean() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    String key = key();
    Map<String,Object> current = Map.of("version", 1L, "provider_code", "", "protocol", "openai_chat",
        "base_url", "", "encrypted_api_key", "", "timeout_ms", 30000, "max_retries", 1,
        "provider_name", "", "provider_model_id", "");
    Map<String,Object> after = Map.of("version", 2L, "provider_code", "openai", "protocol", "openai_chat",
        "base_url", "https://api.example.test/v1", "encrypted_api_key", "v1:encrypted", "timeout_ms", 30000,
        "max_retries", 1, "provider_name", "Example", "provider_model_id", "tag-model", "updated_at", "now");
    when(jdbc.queryForMap(anyString())).thenReturn(current, after);
    AiTagModelAdminController controller = new AiTagModelAdminController(jdbc, key, "");
    var result = controller.save(new AiTagModelAdminController.AiTagModelRequest("openai", "Example", "tag-model",
        "openai_chat", "https://api.example.test/v1", "secret-value", 30000, 1, 1L), "admin-1");

    assertTrue(result.keyConfigured());
    assertTrue(result.configured());
    assertFalse(result.toString().contains("secret-value"));
    verify(jdbc).update(startsWith("update ai_tag_model_config"), eq("openai"), eq("Example"), eq("tag-model"),
        eq("openai_chat"), eq("https://api.example.test/v1"), argThat(v -> v instanceof String && !v.equals("secret-value")),
        eq(30000), eq(1), eq("admin-1"));
    verify(jdbc, never()).update(contains("model_endpoints"), any(Object[].class));
  }

  @Test void rejectsStaleVersionAndProviderChangeWithoutReplacementKey() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("version", 2L, "provider_code", "openai",
        "protocol", "openai_chat", "base_url", "https://api.example.test/v1", "encrypted_api_key", "v1:secret",
        "timeout_ms", 30000, "max_retries", 1, "provider_name", "Example", "provider_model_id", "model"));
    AiTagModelAdminController controller = new AiTagModelAdminController(jdbc, key(), "");
    var request = new AiTagModelAdminController.AiTagModelRequest("openai", "Example", "model",
        "openai_chat", "https://api.example.test/v1", "", 30000, 1, 1L);
    assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> controller.save(request, "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void legacyProtocolSwitchRetainsSavedKeyWithoutReturningIt() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var before = Map.<String,Object>of("version", 1L, "provider_code", "openai", "protocol", "openai_chat",
        "base_url", "https://api.example.test/v1", "encrypted_api_key", "v1:saved", "timeout_ms", 30000,
        "max_retries", 1, "provider_name", "Example", "provider_model_id", "model");
    var after = new java.util.HashMap<>(before);
    after.put("protocol", "openai_responses");
    after.put("updated_at", "now");
    when(jdbc.queryForMap(anyString())).thenReturn(before, after);
    var controller = new AiTagModelAdminController(jdbc,key(),"");
    var request = new AiTagModelAdminController.AiTagModelRequest("openai","Example","model",
        "openai_responses","https://api.example.test/v1/","",30000,1,1L);
    var result = controller.save(request,"admin-1");
    assertEquals("openai_responses",result.protocol());
    assertTrue(result.keyConfigured());
    assertFalse(result.toString().contains("v1:saved"));
    verify(jdbc).update(startsWith("update ai_tag_model_config"),eq("openai"),eq("Example"),eq("model"),
        eq("openai_responses"),eq("https://api.example.test/v1"),eq("v1:saved"),eq(30000),eq(1),eq("admin-1"));
  }

  @Test void switchingProtocolWithNoStoredKeyStillFailsBeforeWriting() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    when(jdbc.queryForMap(anyString(),eq(id))).thenReturn(Map.of("version", 1L, "provider_code", "openai",
        "protocol", "openai_chat", "base_url", "https://api.example.test/v1", "status", "disabled"));
    var controller = new AiTagModelAdminController(jdbc,key(),"");
    var request = new AiTagModelAdminController.AiTagModelConfigRequest("标签","tag","openai","Example","model",
        "openai_responses","https://api.example.test/v1","",30000,1,false,1L);
    assertEquals(400,assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.updateConfig(id,request,"admin-1")).getStatusCode().value());
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void rejectsChangingCredentialTargetWithoutNewKey() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("version", 1L, "provider_code", "openai",
        "protocol", "openai_chat", "base_url", "https://api.example.test/v1", "encrypted_api_key", "v1:secret",
        "timeout_ms", 30000, "max_retries", 1, "provider_name", "Example", "provider_model_id", "model"));
    AiTagModelAdminController controller = new AiTagModelAdminController(jdbc, key(), "");
    var request = new AiTagModelAdminController.AiTagModelRequest("another", "Other", "model",
        "openai_chat", "https://other.example.test/v1", "", 30000, 1, 1L);
    assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> controller.save(request, "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void rejectsCreatingTagModelWithoutApiKeyBeforeDatabaseWrites() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    AiTagModelAdminController controller = new AiTagModelAdminController(jdbc, key(), "");
    var request = new AiTagModelAdminController.AiTagModelConfigRequest("标签模型", "tag-default", "openai",
        "OpenAI", "gpt-tag-1", "openai_chat", "https://api.example.test/v1", "", 30000, 1, false, null);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.createConfig(request, "admin-1"));
    verifyNoInteractions(jdbc);
  }

  @Test void refusesDeletingAnActiveTagModel() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    when(jdbc.queryForMap(anyString(), eq(id))).thenReturn(Map.of("status", "active", "model_code", "tag-default"));
    AiTagModelAdminController controller = new AiTagModelAdminController(jdbc, key(), "");
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.deleteConfig(id, "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void recordsDeletionWhileTheAuditForeignKeyStillResolves() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    when(jdbc.queryForMap(anyString(),eq(id))).thenReturn(Map.of(
        "status","disabled","model_code","tag-old","protocol","openai_responses","encrypted_api_key","hidden"));
    when(jdbc.update(startsWith("delete from ai_tag_model_configs"),eq(id))).thenReturn(1);
    new AiTagModelAdminController(jdbc,key(),"").deleteConfig(id,"admin-1");
    var order = inOrder(jdbc);
    order.verify(jdbc).update(contains("insert into ai_tag_model_configs_audits"),any(UUID.class),eq(id),
        eq("tag-old"),eq("admin-1"),argThat((String before) -> !before.contains("hidden")),contains("\"deleted\":true"));
    order.verify(jdbc).update(startsWith("delete from ai_tag_model_configs"),eq(id));
  }

  @Test void rejectsStaleTagModelVersionBeforeChangingConfiguration() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID id = UUID.randomUUID();
    when(jdbc.queryForMap(anyString(), eq(id))).thenReturn(Map.of("version", 4L, "provider_code", "openai",
        "protocol", "openai_chat", "base_url", "https://api.example.test/v1", "encrypted_api_key", "v1:secret",
        "status", "disabled", "provider_name", "OpenAI", "provider_model_id", "gpt-tag-1", "model_code", "tag-default"));
    AiTagModelAdminController controller = new AiTagModelAdminController(jdbc, key(), "");
    var request = new AiTagModelAdminController.AiTagModelConfigRequest("标签模型", "tag-default", "openai",
        "OpenAI", "gpt-tag-1", "openai_chat", "https://api.example.test/v1", "", 30000, 1, false, 3L);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.updateConfig(id, request, "admin-1"));
    verify(jdbc, never()).update(startsWith("update ai_tag_model_configs"), any(Object[].class));
  }
}
