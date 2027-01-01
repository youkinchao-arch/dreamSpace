package com.dreamspace.admin.generation;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.admin.models.ModelAdminErrorHandler;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GenerationReviewHttpTest {
  private JdbcTemplate jdbc;
  private AdminAuthService auth;
  private MockMvc mvc;
  private ObjectStorage storage;
  private static final UUID ASSET_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID TASK_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");

  @BeforeEach void setup() throws Exception {
    jdbc = mock(JdbcTemplate.class);
    DataSource ds=mock(DataSource.class);
    when(ds.getConnection()).thenReturn(mock(java.sql.Connection.class));
    when(jdbc.getDataSource()).thenReturn(ds);
    auth = mock(AdminAuthService.class);
    storage = mock(ObjectStorage.class);
    mvc = MockMvcBuilders.standaloneSetup(new GenerationReviewController(jdbc, storage))
        .setControllerAdvice(new ModelAdminErrorHandler())
        .addFilters(new AdminAuthFilter(auth)).build();
    clearInvocations(jdbc);
  }

  @Test void anonymousPreviewCannotReadDatabaseOrStorage() throws Exception {
    mvc.perform(get("/api/admin/generation/assets/" + ASSET_ID + "/preview"))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void expiredAdminSessionCannotPreview() throws Exception {
    doThrow(new AdminAuthService.UnauthorizedException()).when(auth).require("expired");
    mvc.perform(get("/api/admin/generation/assets/" + ASSET_ID + "/preview")
        .header("Authorization", "Bearer expired")).andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void manualReleaseRequiresBothWritePermissionsAndServerIdentity() throws Exception {
    String route="/api/admin/generation/tasks/"+TASK_ID+"/release";
    for (String permission : List.of("generation.read","generation.write","entitlements.write")) {
      when(auth.require("single-role")).thenReturn(new AdminAuthService.Session("E1",
          java.time.Instant.now().plusSeconds(60),new String[]{permission}));
      mvc.perform(post(route).header("Authorization","Bearer single-role").contentType("application/json").content("{}"))
          .andExpect(status().isForbidden());
    }
    when(auth.require("both")).thenReturn(new AdminAuthService.Session("E2",
        java.time.Instant.now().plusSeconds(60), new String[]{"generation.write","entitlements.write"}));
    mvc.perform(post(route).header("Authorization","Bearer both").contentType("application/json").content("{}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void adminCanPreviewPendingAssetWithoutMakingItDownloadable() throws Exception {
    byte[] image = new byte[]{1, 2, 3};
    when(jdbc.queryForMap(contains("review_status in ('pending','approved')"), eq(ASSET_ID))).thenReturn(Map.of("object_key","private/pending.png","content_type","image/png"));
    when(jdbc.queryForMap(contains("review_status='approved'"), eq(ASSET_ID))).thenThrow(new EmptyResultDataAccessException(1));
    when(storage.exists("private/pending.png")).thenReturn(true);
    when(storage.get("private/pending.png")).thenReturn(new ByteArrayInputStream(image));
    mvc.perform(get("/api/admin/generation/assets/" + ASSET_ID + "/preview")
        .header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(content().bytes(image))
        .andExpect(header().string("Cache-Control", "no-store"));
    mvc.perform(get("/api/admin/generation/assets/" + ASSET_ID + "/download")
        .header("Authorization", "Bearer valid")).andExpect(status().isNotFound());
    verify(storage, times(1)).get("private/pending.png");
  }

  @Test void rejectedOrMissingAssetCannotBePreviewed() throws Exception {
    when(jdbc.queryForMap(contains("review_status in ('pending','approved')"), eq(ASSET_ID))).thenThrow(new EmptyResultDataAccessException(1));
    mvc.perform(get("/api/admin/generation/assets/" + ASSET_ID + "/preview")
        .header("Authorization", "Bearer valid")).andExpect(status().isNotFound());
    verifyNoInteractions(storage);
  }

  @Test void missingStoredFileReturns404() throws Exception {
    when(jdbc.queryForMap(contains("review_status in ('pending','approved')"), eq(ASSET_ID))).thenReturn(Map.of("object_key","private/missing.png","content_type","image/png"));
    mvc.perform(get("/api/admin/generation/assets/" + ASSET_ID + "/preview")
        .header("Authorization", "Bearer valid")).andExpect(status().isNotFound());
    verify(storage, never()).get(anyString());
  }

  @Test void anonymousListDoesNotReachDatabase() throws Exception {
    mvc.perform(get("/api/admin/generation/tasks")).andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc);
  }

  @Test void invalidStatusIsSafeBadRequest() throws Exception {
    mvc.perform(get("/api/admin/generation/tasks?status=unknown").header("Authorization", "Bearer valid"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"));
    verifyNoMoreInteractions(jdbc);
  }

  @Test void riskSummaryIsReadOnlyAndReportsCurrentQueue() throws Exception {
    when(jdbc.queryForObject("select review_required from generation_review_policy where id=1", Boolean.class)).thenReturn(false);
    when(jdbc.queryForObject("select updated_at from generation_review_policy where id=1", java.time.OffsetDateTime.class)).thenReturn(java.time.OffsetDateTime.parse("2026-10-02T10:00:00Z"));
    when(jdbc.queryForObject(startsWith("select count(*) from generation_tasks where status='reviewing'"), eq(Long.class), any(Object[].class))).thenReturn(2L);
    when(jdbc.queryForObject(startsWith("select count(*) from generation_assets"), eq(Long.class), any(Object[].class))).thenReturn(3L);
    when(jdbc.queryForObject("select count(*) from generation_tasks where status='reconciliation_required'", Long.class, new Object[]{})).thenReturn(1L);
    when(jdbc.queryForObject(startsWith("select min(created_at) from generation_tasks"), eq(java.time.OffsetDateTime.class), any(Object[].class))).thenReturn(java.time.OffsetDateTime.parse("2026-10-02T09:00:00Z"));
    when(jdbc.queryForObject(contains("where status in ('reviewing','reconciliation_required')"), eq(Long.class), any(Object[].class))).thenReturn(2L);
    mvc.perform(get("/api/admin/generation/risk-summary").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reviewRequired").value(false))
        .andExpect(jsonPath("$.reviewingTasks").value(2))
        .andExpect(jsonPath("$.pendingAssets").value(3))
        .andExpect(jsonPath("$.reconciliationTasks").value(1))
        .andExpect(jsonPath("$.recentReviewTasks24h").value(2));
    verify(jdbc, never()).update(anyString(), (Object[]) any());
  }

  @Test void validListReturnsRowsWithoutCredentialFields() throws Exception {
    when(jdbc.queryForList(anyString(), eq("reviewing")))
        .thenReturn(List.of(Map.of("id", "task-1", "status", "reviewing", "prompt", "hello")));
    mvc.perform(get("/api/admin/generation/tasks").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("reviewing"))
        .andExpect(jsonPath("$[0].apiKey").doesNotExist());
    verify(auth).require("valid");
  }

  @Test void directTaskLookupDoesNotDependOnReviewListWindow() throws Exception {
    when(jdbc.queryForMap(contains("where t.id=?"), eq(TASK_ID)))
        .thenReturn(Map.of("id", TASK_ID.toString(), "status", "succeeded", "prompt", "cross-day settlement"));
    mvc.perform(get("/api/admin/generation/tasks/" + TASK_ID).header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("succeeded"))
        .andExpect(jsonPath("$.prompt").value("cross-day settlement"));
    verify(jdbc, never()).queryForList(contains("limit 100"), any(Object[].class));
  }

  @Test void missingDirectTaskReturnsNotFound() throws Exception {
    when(jdbc.queryForMap(contains("where t.id=?"), eq(TASK_ID)))
        .thenThrow(new EmptyResultDataAccessException(1));
    mvc.perform(get("/api/admin/generation/tasks/" + TASK_ID).header("Authorization", "Bearer valid"))
        .andExpect(status().isNotFound());
  }

  @Test void publishingInspirationRejectsInvalidAssetIndex() {
    var controller = new GenerationReviewController(jdbc, storage);
    var error = assertThrows(ResponseStatusException.class, () -> controller.publishInspiration(
        TASK_ID, new GenerationReviewController.InspirationRequest(null)));
    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).queryForMap(anyString(), any(Object[].class));
  }

  @Test void batchPublishRouteRequiresWritePermissionAndValidatesBeforeDatabaseAccess() throws Exception {
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", java.time.Instant.now().plusSeconds(60), new String[]{"generation.write"}));
    mvc.perform(post("/api/admin/generation/inspirations/batch-publish")
        .header("Authorization", "Bearer write-token")
        .contentType("application/json").content("{\"assetIds\":[]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("请选择 1 至 500 件作品"));
    verifyNoInteractions(jdbc);
  }

  @Test void batchPublishTasksRouteValidatesTaskCountBeforeDatabaseAccess() throws Exception {
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", java.time.Instant.now().plusSeconds(60), new String[]{"generation.write"}));
    mvc.perform(post("/api/admin/generation/inspirations/batch-publish-tasks")
        .header("Authorization", "Bearer write-token")
        .contentType("application/json").content("{\"taskIds\":[]}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("请选择 1 至 100 个生成任务"));
    verifyNoInteractions(jdbc);
  }

  @Test void batchInspirationRejectsNullIdsBeforeDatabaseAccess() {
    var controller = new GenerationReviewController(jdbc, storage);
    clearInvocations(jdbc);
    var error = assertThrows(ResponseStatusException.class, () -> controller.updateInspirationsStatus(
        new GenerationReviewController.InspirationBatchStatusRequest(java.util.Collections.singletonList(null), "published")));
    assertEquals(400, error.getStatusCode().value());
    verifyNoInteractions(jdbc);
  }

  @Test void batchStatusRouteIsNotParsedAsAnInspirationId() throws Exception {
    when(auth.require("write-token")).thenReturn(new AdminAuthService.Session("E001", java.time.Instant.now().plusSeconds(60), new String[]{"generation.write"}));
    mvc.perform(patch("/api/admin/generation/inspirations/batch-status")
        .header("Authorization", "Bearer write-token")
        .contentType("application/json").content("{\"ids\":[],\"publishStatus\":\"published\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("请选择 1 至 500 条灵感"));
  }

  @Test void deletingInspirationLocksTaskAndRemovesAssociation() throws Exception {
    UUID inspirationId = UUID.randomUUID();
    when(jdbc.queryForList(contains("select a.task_id,a.id asset_id"),eq(inspirationId)))
        .thenReturn(List.of(Map.of("task_id",TASK_ID,"asset_id",ASSET_ID)));
    when(jdbc.update("delete from inspiration_items where id=?", inspirationId)).thenReturn(1);
    mvc.perform(delete("/api/admin/generation/inspirations/" + inspirationId)
        .header("Authorization", "Bearer valid"))
        .andExpect(status().isNoContent());
    verify(jdbc).update("delete from inspiration_items where id=?", inspirationId);
  }

  @Test void retryOnlyAcceptsGenerationWritersAndAnExactNonNegativeRevision() throws Exception {
    String path="/api/admin/generation/tasks/"+TASK_ID+"/retry-download";
    mvc.perform(post(path).contentType("application/json").content("{\"revision\":0}"))
        .andExpect(status().isUnauthorized());
    when(auth.require("viewer")).thenReturn(new AdminAuthService.Session("E1",
        java.time.Instant.now().plusSeconds(60),new String[]{"generation.read","entitlements.write"}));
    mvc.perform(post(path).header("Authorization","Bearer viewer").contentType("application/json").content("{\"revision\":0}"))
        .andExpect(status().isForbidden());
    when(auth.require("writer")).thenReturn(new AdminAuthService.Session("E2",
        java.time.Instant.now().plusSeconds(60),new String[]{"generation.write"}));
    for (String input:List.of("{}","{\"revision\":-1}","{\"revision\":0,\"url\":\"https://test.invalid/\"}",
        "{\"revision\":0.91}","{\"revision\":9999999999}","{\"revision\":\"0\"}"))
      mvc.perform(post(path).header("Authorization","Bearer writer").contentType("application/json").content(input))
          .andExpect(status().isBadRequest());
    verifyNoInteractions(jdbc,storage);
  }
}
