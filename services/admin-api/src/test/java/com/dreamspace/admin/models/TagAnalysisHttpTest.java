package com.dreamspace.admin.models;

import com.dreamspace.admin.auth.AdminAuthErrorHandler;
import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.admin.settings.TagAnalysisSettingsAdminController;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TagAnalysisHttpTest {
  private static final String SETTINGS = "/api/admin/system-settings/tag-analysis";
  private static final String TEST = "/api/admin/models/ai-tag-analysis/{id}/test";

  @Test void protectsBothWritesAndKeepsTheTwoPermissionsIndependent() throws Exception {
    var auth = mock(AdminAuthService.class);
    for (String permission : List.of("system_settings.read","system_settings.write","models.read","models.write"))
      when(auth.require(permission)).thenReturn(new AdminAuthService.Session(
          "staff",Instant.now().plusSeconds(60),new String[]{permission}));
    var settings = mock(TagAnalysisSettingsAdminController.class);
    var models = mock(AiTagModelAdminController.class);
    var mvc = MockMvcBuilders.standaloneSetup(settings,models).addFilters(new AdminAuthFilter(auth)).build();
    UUID id = UUID.randomUUID();
    mvc.perform(get(SETTINGS)).andExpect(status().isUnauthorized());
    mvc.perform(post(TEST,id)).andExpect(status().isUnauthorized());
    for (String permission : List.of("models.read","system_settings.write"))
      mvc.perform(post(TEST,id).header("Authorization","Bearer "+permission)).andExpect(status().isForbidden());
    for (String permission : List.of("system_settings.read","models.write"))
      mvc.perform(put(SETTINGS).header("Authorization","Bearer "+permission)).andExpect(status().isForbidden());
    verifyNoInteractions(models,settings);
    mvc.perform(get(SETTINGS).header("Authorization","Bearer system_settings.read")).andExpect(status().isOk());
    mvc.perform(put(SETTINGS).header("Authorization","Bearer system_settings.write").contentType("application/json")
        .content("{\"enabled\":true,\"expectedVersion\":2}")).andExpect(status().isOk());
    mvc.perform(post(TEST,id).header("Authorization","Bearer models.write").contentType("application/json")
        .content("{\"expectedVersion\":7}")).andExpect(status().isOk());
    verify(settings).get();
    verify(settings).save(new TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest(true,2L),"staff");
    verify(models).testConfig(id,new AiTagModelAdminController.ProbeRequest(7L));
  }

  @Test void safeDiagnosticsReachTheWebClientWithTheGlobalFallbackInstalled() throws Exception {
    var settings = mock(TagAnalysisSettingsAdminController.class);
    var models = mock(AiTagModelAdminController.class);
    when(models.testConfig(any(),any())).thenThrow(new ResponseStatusException(
        HttpStatus.UNPROCESSABLE_ENTITY, "服务商额度不足（HTTP 429）"));
    when(settings.save(any(),any())).thenThrow(new ResponseStatusException(
        HttpStatus.CONFLICT, "系统设置已被其他管理员更新，请刷新后重试"));
    var mvc = MockMvcBuilders.standaloneSetup(settings,models)
        .setControllerAdvice(new AdminAuthErrorHandler(),new AiTagModelAdminController.Errors(),
            new TagAnalysisSettingsAdminController.Errors()).build();
    mvc.perform(post(TEST,UUID.randomUUID()).contentType("application/json").content("{\"expectedVersion\":2}"))
        .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"))
        .andExpect(jsonPath("$.message").value("服务商额度不足（HTTP 429）"));
    mvc.perform(put(SETTINGS).contentType("application/json").content("{\"enabled\":true,\"expectedVersion\":2}"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SYSTEM_SETTINGS_ERROR"))
        .andExpect(jsonPath("$.message").value("系统设置已被其他管理员更新，请刷新后重试"));
  }
}
