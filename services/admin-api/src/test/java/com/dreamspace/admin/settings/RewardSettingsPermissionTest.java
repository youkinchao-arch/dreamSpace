package com.dreamspace.admin.settings;

import com.dreamspace.admin.auth.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RewardSettingsPermissionTest {
  private static final String PATH = "/api/admin/system-settings/rewards";

  @Test void requiresSystemSettingsPermissionsAndUsesRealActor() throws Exception {
    var controller = mock(RewardSettingsAdminController.class);
    var auth = mock(AdminAuthService.class);
    for (String role : List.of("operations.read","system_settings.read","system_settings.write"))
      when(auth.require(role)).thenReturn(new AdminAuthService.Session("staff",Instant.now().plusSeconds(60),new String[]{role}));
    var mvc = MockMvcBuilders.standaloneSetup(controller).addFilters(new AdminAuthFilter(auth)).build();
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).header("Authorization","Bearer operations.read")).andExpect(status().isForbidden());
    mvc.perform(put(PATH).header("Authorization","Bearer system_settings.read").contentType("application/json").content("{}"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(controller);
    mvc.perform(get(PATH).header("Authorization","Bearer system_settings.read")).andExpect(status().isOk());
    mvc.perform(put(PATH).header("Authorization","Bearer system_settings.write").contentType("application/json")
        .content("""
            {"version":1,"checkinPoints":0,"invitePoints":100000}
            """)).andExpect(status().isOk());
    verify(controller).get();
    verify(controller).save(new RewardSettingsAdminController.Input(1L,0,100000),"staff");
  }

  @Test void staleRateHasAnActionableErrorEvenWithGlobalAdviceInstalled() throws Exception {
    var controller = mock(RewardSettingsAdminController.class);
    when(controller.save(any(),any())).thenThrow(new org.springframework.web.server.ResponseStatusException(
        org.springframework.http.HttpStatus.CONFLICT,"奖励点数已由其他管理员修改，请刷新后再保存"));
    MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new AdminAuthErrorHandler(),new RewardSettingsErrorHandler()).build()
        .perform(put(PATH).requestAttr("dreamspace.admin.employeeNo","test").contentType("application/json")
            .content("{\"version\":2,\"checkinPoints\":20,\"invitePoints\":50}"))
        .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SYSTEM_SETTINGS_ERROR"))
        .andExpect(jsonPath("$.message").value("奖励点数已由其他管理员修改，请刷新后再保存"));
  }

  @Test void rejectsCoercionOverflowAndOutOfRangeBeforeTouchingDatabase() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var mvc = MockMvcBuilders.standaloneSetup(new RewardSettingsAdminController(jdbc))
        .setControllerAdvice(new AdminAuthErrorHandler(),new RewardSettingsErrorHandler()).build();
    for (String v : List.of("-1","100001","2.5","true","\"20\"","null","99999999999999999999")) {
      for (String key : List.of("checkinPoints","invitePoints")) {
        var body = new java.util.HashMap<String,Object>();
        body.put("version",1); body.put("checkinPoints",20); body.put("invitePoints",50);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        body.put(key,mapper.readTree(v));
        mvc.perform(put(PATH).requestAttr("dreamspace.admin.employeeNo","test").contentType("application/json")
            .content(mapper.writeValueAsString(body))).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("SYSTEM_SETTINGS_ERROR"));
      }
    }
    verifyNoInteractions(jdbc);
  }
}
