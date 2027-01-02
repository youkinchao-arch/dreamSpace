package com.dreamspace.admin.settings;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dreamspace.shared.security.CredentialCipher;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class SystemSettingsAdminControllerTest {
  private static final String KEY = "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=";

  @Test void invalidTemplateVariablesAndExecutableMarkupAreRejectedBeforeDatabaseAccess() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var controller = new SystemSettingsAdminController(jdbc, KEY, "", "造梦空间");
    assertThrows(ResponseStatusException.class, () -> controller.saveTemplate("zh-CN",
        new SystemSettingsAdminController.TemplateRequest("主题", "<p>{{unknown}} {{code}}</p>"), new MockHttpServletRequest()));
    assertThrows(ResponseStatusException.class, () -> controller.saveTemplate("zh-CN",
        new SystemSettingsAdminController.TemplateRequest("主题", "<p onclick=\"alert(1)\">{{code}}</p>"), new MockHttpServletRequest()));
    verifyNoInteractions(jdbc);
  }

  @Test void saveLeavesBlankPasswordAloneAndNeverReturnsEncryptedOrPlainSecret() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(contains("select smtp_host"))).thenReturn(Map.of(
        "smtp_host", "smtp.example.com", "smtp_port", 587, "smtp_username", "mail@example.com",
        "encrypted_password", "already-configured", "from_email", "mail@example.com", "from_name", "Dream Space",
        "tls_mode", "starttls", "updated_at", "now"));
    var controller = new SystemSettingsAdminController(jdbc, KEY, "", "造梦空间");
    var request = new SystemSettingsAdminController.MailSettingsRequest(
        "smtp.example.com", 587, "mail@example.com", "", "mail@example.com", "Dream Space", "starttls");
    var result = controller.saveMailSettings(request, new MockHttpServletRequest());
    assertTrue(result.passwordConfigured());
    assertEquals("梦貘 AI", result.fromName());
    assertFalse(result.toString().contains("already-configured"));
    verify(jdbc).update(contains("encrypted_password=coalesce(?,encrypted_password)"),
        eq("smtp.example.com"), eq(587), eq("mail@example.com"), isNull(), eq("mail@example.com"),
        eq("梦貘 AI"), eq("starttls"), eq("unknown"));
  }

  @Test void defaultTemplateRestoreReturnsOfficialTemplateWithoutPersistingUntilSave() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    var controller = new SystemSettingsAdminController(jdbc, KEY, "", "造梦空间");
    var result = controller.restoreTemplate("en", new MockHttpServletRequest());
    assertEquals("en", result.language());
    assertTrue(result.subject().contains("{{site_name}}"));
    assertTrue(result.htmlBody().contains("{{code}}"));
    assertDoesNotThrow(() -> SystemSettingsAdminController.validateTemplate(
        new SystemSettingsAdminController.TemplateRequest(result.subject(), result.htmlBody())));
    verifyNoInteractions(jdbc);
  }
}
