package com.dreamspace.admin.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class TagAnalysisSettingsAdminControllerTest {
  @Test void configuredSupportedModelCanBeEnabledButDefaultsOff() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled", false, "version", 1L, "model_configured", true,
        "protocol", "openai_chat", "base_url", "https://example.test/v1", "updated_at", "2026-12-29T00:00:00Z"));
    var value = new TagAnalysisSettingsAdminController(jdbc).get();
    assertFalse(value.enabled());
    assertTrue(value.available());
    assertTrue(value.modelConfigured());
    assertTrue(value.reason().contains("可以开启"));
  }

  @Test void responsesSupportsTheSameSwitchAndAuditAsChat() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled",false,"version",5L,"model_configured",true,
        "protocol","openai_responses","base_url","https://example.test/v1/responses"));
    var controller = new TagAnalysisSettingsAdminController(jdbc);
    assertTrue(controller.get().available());
    controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true,5L),"admin-1");
    verify(jdbc).update(startsWith("update system_tag_analysis_settings"),eq(true),eq("admin-1"));
    verify(jdbc).update(contains("setting_audits"),any(java.util.UUID.class),eq("admin-1"),
        eq("{\"enabled\":false}"),eq("{\"enabled\":true}"));
  }

  @Test void legacyAddressForTheOtherProtocolBlocksEnableWithoutSendingAnything() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled",false,"version",1L,"model_configured",true,
        "protocol","openai_chat","base_url","https://example.test/v1/responses"));
    var controller = new TagAnalysisSettingsAdminController(jdbc);
    assertFalse(controller.get().available());
    assertTrue(controller.get().reason().contains("API 地址"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true, 1L), "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void unsupportedProtocolCannotEnableButCanAlwaysDisable() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled",false,"version",1L,"model_configured",true,"protocol","custom"));
    var controller = new TagAnalysisSettingsAdminController(jdbc);
    assertFalse(controller.get().available());
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true, 1L), "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled",true,"version",2L));
    controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(false, 2L), "admin-1");
    verify(jdbc).update(startsWith("update system_tag_analysis_settings"), eq(false), eq("admin-1"));
    verify(jdbc).update(contains("update generation_tag_analyses"), eq(2L));
    verify(jdbc).update(contains("setting_audits"), any(java.util.UUID.class), eq("admin-1"),eq("{\"enabled\":true}"),eq("{\"enabled\":false}"));
  }

  @Test void enablingWritesVersionAndAuditButRepeatedStateDoesNotChangeTheEpoch() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled",false,"version",1L,"model_configured",true,
        "protocol","openai_chat","base_url","https://example.test"));
    var controller = new TagAnalysisSettingsAdminController(jdbc);
    controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true,1L), "admin-1");
    verify(jdbc).update(contains("version=version+1"),eq(true),eq("admin-1"));
    verify(jdbc).update(contains("setting_audits"),any(java.util.UUID.class),eq("admin-1"),eq("{\"enabled\":false}"),eq("{\"enabled\":true}"));
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled",true,"version",2L,"model_configured",true,
        "protocol","openai_chat","base_url","https://example.test"));
    controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true,2L), "admin-1");
    verify(jdbc,times(1)).update(contains("version=version+1"),eq(true),eq("admin-1"));
  }

  @Test void refusesEnableWithoutAnyWrite() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled", false, "version", 1L));
    var controller = new TagAnalysisSettingsAdminController(jdbc);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true, 1L), "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void rejectsStaleVersion() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled", false, "version", 4L));
    var controller = new TagAnalysisSettingsAdminController(jdbc);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> controller.save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(false, 3L), "admin-1"));
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }
}
