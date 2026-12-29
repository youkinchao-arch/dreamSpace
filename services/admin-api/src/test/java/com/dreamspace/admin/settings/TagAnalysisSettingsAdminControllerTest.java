package com.dreamspace.admin.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class TagAnalysisSettingsAdminControllerTest {
  @Test void reportsDefaultOffAndExecutorUnavailableEvenWhenModelIsConfigured() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("enabled", false, "version", 1L, "model_configured", true,
        "updated_at", "2026-12-29T00:00:00Z"));
    var value = new TagAnalysisSettingsAdminController(jdbc).get();
    assertFalse(value.enabled());
    assertFalse(value.available());
    assertTrue(value.modelConfigured());
    assertTrue(value.reason().contains("尚未接入"));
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
