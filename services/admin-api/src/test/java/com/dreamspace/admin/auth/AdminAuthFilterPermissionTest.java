package com.dreamspace.admin.auth;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

class AdminAuthFilterPermissionTest {
  private AdminAuthService auth;
  private JdbcTemplate jdbc;
  private MockMvc mvc;

  @BeforeEach void setUp() {
    auth = mock(AdminAuthService.class);
    jdbc = mock(JdbcTemplate.class);
    mvc = MockMvcBuilders.standaloneSetup(new ProbeController(), new AdminAuthController(auth))
        .addFilters(new AdminAuthFilter(auth, jdbc)).build();
  }

  @Test void missingCredentialsReturnStableJsonErrorWithRequestId() throws Exception {
    mvc.perform(get("/api/admin/models").header("X-Request-Id", "req-auth-1"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("X-Request-Id", "req-auth-1"))
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
        .andExpect(jsonPath("$.requestId").value("req-auth-1"));
  }

  @Test void ownSessionAndLogoutNeedAuthenticationButNoAdministrativePermission() throws Exception {
    when(auth.require("session-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[0]));
    mvc.perform(get("/api/admin/auth/me").header("Authorization", "Bearer session-token"))
        .andExpect(status().isOk());
    mvc.perform(post("/api/admin/auth/logout").header("Authorization", "Bearer session-token"))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/admin/auth/me")).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/admin/auth/logout")).andExpect(status().isUnauthorized());
    verify(auth).logout("session-token");
    verify(jdbc).update(contains("insert into admin_operation_audits"), eq("E001"), eq("POST"),
        eq("/api/admin/auth/logout"), eq(204), anyString());
  }

  @Test void auditReadRemainsRestrictedToAdminAuthPermission() throws Exception {
    when(auth.require("session-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"access.read"}));
    when(auth.require("audit-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"admin.auth"}));
    mvc.perform(get("/api/admin/access/audits").header("Authorization", "Bearer session-token"))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/admin/access/audits").header("Authorization", "Bearer audit-token"))
        .andExpect(status().isOk());
    verifyNoInteractions(jdbc);
  }

  @Test void readPermissionAllowsGet() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"models.read"}));
    mvc.perform(get("/api/admin/models").header("Authorization", "Bearer read-token"))
        .andExpect(status().isOk());
  }

  @Test void authenticatedAdminCanDeleteInspirationWithoutDedicatedPermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"generation.read"}));
    mvc.perform(delete("/api/admin/generation/inspirations/00000000-0000-0000-0000-000000000001")
        .header("Authorization", "Bearer read-token").header("X-Request-Id", "inspiration-delete-1"))
        .andExpect(status().isOk());
    verify(jdbc).update(contains("insert into admin_operation_audits"), eq("E001"), eq("DELETE"),
        eq("/api/admin/generation/inspirations/00000000-0000-0000-0000-000000000001"), eq(200), eq("inspiration-delete-1"));
  }

  @Test void inspirationBatchStatusRequiresGenerationWritePermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"generation.read"}));
    mvc.perform(patch("/api/admin/generation/inspirations/batch-status").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"generation.write"}));
    mvc.perform(patch("/api/admin/generation/inspirations/batch-status").header("Authorization", "Bearer write-token"))
        .andExpect(status().isOk());
  }

  @Test void inspirationDeleteStillRequiresAdminAuthentication() throws Exception {
    mvc.perform(delete("/api/admin/generation/inspirations/00000000-0000-0000-0000-000000000001"))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc);
  }

  @Test void missingWritePermissionReturnsForbiddenBeforeController() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"models.read"}));
    mvc.perform(post("/api/admin/models").header("Authorization", "Bearer read-token").header("X-Request-Id", "req-forbidden-1"))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("FORBIDDEN"))
        .andExpect(jsonPath("$.requestId").value("req-forbidden-1"));
    verifyNoInteractions(jdbc);
  }

  @Test void emptyPermissionSetIsDeniedForProtectedEndpoint() throws Exception {
    when(auth.require("empty-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[0]));
    mvc.perform(get("/api/admin/models").header("Authorization", "Bearer empty-token"))
        .andExpect(status().isForbidden());
  }

  @Test void credentialRotationRequiresDedicatedPermission() throws Exception {
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"models.write"}));
    mvc.perform(post("/api/admin/models/credentials/reencrypt").header("Authorization", "Bearer write-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void dedicatedCredentialRotationPermissionAllowsEndpoint() throws Exception {
    when(auth.require("rotate-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"models.credentials.rotate"}));
    mvc.perform(post("/api/admin/models/credentials/reencrypt").header("Authorization", "Bearer rotate-token"))
        .andExpect(status().isOk());
  }

  @Test void accessReadRequiresAccessReadPermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"users.read"}));
    mvc.perform(get("/api/admin/access/roles").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void accessWriteRequiresAccessWritePermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"access.read"}));
    mvc.perform(put("/api/admin/access/users/00000000-0000-0000-0000-000000000001").header("Authorization", "Bearer read-token")
        .contentType("application/json").content("{\"roleCodes\":[\"OPS_ADMIN\"]}"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void rolePermissionWritesRequireDedicatedSuperAdminPermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"access.write"}));
    mvc.perform(put("/api/admin/access/roles/OPS_ADMIN/permissions").header("Authorization", "Bearer read-token")
        .contentType("application/json").content("{\"permissionCodes\":[\"users.read\"]}"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void rolePermissionReadUsesAccessReadPermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"access.read"}));
    mvc.perform(get("/api/admin/access/roles/OPS_ADMIN/permissions").header("Authorization", "Bearer read-token"))
        .andExpect(status().isOk());
  }

  @Test void refundsReadRequiresEntitlementsRead() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"users.read"}));
    mvc.perform(get("/api/admin/refunds").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void refundsWriteRequiresEntitlementsWrite() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"entitlements.read"}));
    mvc.perform(post("/api/admin/refunds").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void paymentRefundReadAndWriteRequireEntitlementPermissions() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"entitlements.read"}));
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"entitlements.write"}));
    mvc.perform(get("/api/admin/payments/refunds").header("Authorization", "Bearer read-token"))
        .andExpect(status().isOk());
    mvc.perform(post("/api/admin/payments/refunds/00000000-0000-0000-0000-000000000001/complete")
        .header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/admin/payments/refunds/00000000-0000-0000-0000-000000000001/complete")
        .header("Authorization", "Bearer write-token"))
        .andExpect(status().isOk());
  }

  @Test void announcementsReadRequiresAnnouncementPermission() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"operations.read"}));
    mvc.perform(get("/api/admin/announcements").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void systemSettingsReadAndWriteUseSeparatePermissions() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"system_settings.read"}));
    mvc.perform(get("/api/admin/system-settings/mail").header("Authorization", "Bearer read-token"))
        .andExpect(status().isOk());
    mvc.perform(post("/api/admin/system-settings/mail/test-connection").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(jdbc);
  }

  @Test void instanceEvidenceRequiresOperationsReadAndDoesNotCreateAnAuditWrite() throws Exception {
    when(auth.require("read-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"users.read"}));
    mvc.perform(get("/api/admin/operations/monitor/instances").header("Authorization", "Bearer read-token"))
        .andExpect(status().isForbidden());
    when(auth.require("ops-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"operations.read"}));
    mvc.perform(get("/api/admin/operations/monitor/instances").header("Authorization", "Bearer ops-token"))
        .andExpect(status().isOk());
    verifyNoInteractions(jdbc);
  }

  @Test void writeRequestIsAuditedAfterResponse() throws Exception {
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"models.write"}));
    mvc.perform(post("/api/admin/models").header("Authorization", "Bearer write-token").header("X-Request-Id", "r-1"))
        .andExpect(status().isOk());
    verify(jdbc).update(contains("insert into admin_operation_audits"), eq("E001"), eq("POST"), eq("/api/admin/models"), eq(200), eq("r-1"));
  }

  @Test void failedWriteIsAuditedWithFinalResponseStatus() throws Exception {
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", Instant.now().plusSeconds(60), new String[]{"models.write"}));
    mvc.perform(post("/api/admin/models/failing").header("Authorization", "Bearer write-token").header("X-Request-Id", "r-fail"))
        .andExpect(status().isBadRequest());
    verify(jdbc).update(contains("insert into admin_operation_audits"), eq("E001"), eq("POST"), eq("/api/admin/models/failing"), eq(400), eq("r-fail"));
  }

  @Controller
  static class ProbeController {
    @GetMapping("/api/admin/access/audits") @ResponseBody List<String> audit() { return List.of("ok"); }
    @GetMapping("/api/admin/payments/refunds") @ResponseBody List<String> paymentRefundsRead() { return List.of("ok"); }
    @PostMapping("/api/admin/payments/refunds/{id}/complete") @ResponseBody String paymentRefundsWrite() { return "ok"; }
    @GetMapping("/api/admin/operations/monitor/instances") @ResponseBody List<String> instances() { return List.of("ok"); }
    @GetMapping("/api/admin/models") @ResponseBody List<String> read() { return List.of("ok"); }
    @DeleteMapping("/api/admin/generation/inspirations/{id}") @ResponseBody String deleteInspiration() { return "ok"; }
    @PatchMapping("/api/admin/generation/inspirations/batch-status") @ResponseBody String inspirationBatchStatus() { return "ok"; }
    @PostMapping("/api/admin/models/credentials/reencrypt") @ResponseBody String reencrypt() { return "ok"; }
    @PostMapping("/api/admin/models") @ResponseBody String write() { return "ok"; }
    @PostMapping("/api/admin/models/failing") @ResponseBody String failing() { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid model"); }
    @GetMapping("/api/admin/access/roles/{code}/permissions") @ResponseBody List<String> rolePermissionRead() { return List.of("ok"); }
    @GetMapping("/api/admin/system-settings/mail") @ResponseBody List<String> systemSettingsRead() { return List.of("ok"); }
    @PostMapping("/api/admin/system-settings/mail/test-connection") @ResponseBody List<String> systemSettingsWrite() { return List.of("ok"); }
  }
}
