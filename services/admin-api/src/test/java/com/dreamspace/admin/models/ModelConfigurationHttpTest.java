package com.dreamspace.admin.models;

import com.dreamspace.admin.auth.AdminAuthConfiguration;
import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HTTP serialization, safe errors and actual servlet filter configuration; no real Redis/DB. */
class ModelConfigurationHttpTest {
  private JdbcTemplate jdbc;
  private AdminAuthService auth;
  private MockMvc mvc;

  @BeforeEach void setup() {
    jdbc = mock(JdbcTemplate.class);
    auth = mock(AdminAuthService.class);
    try (var context = new AnnotationConfigApplicationContext()) {
      context.registerBean(AdminAuthService.class, () -> auth);
      context.register(AdminAuthConfiguration.class);
      context.refresh();
      var cors = context.getBean("adminCorsFilter", FilterRegistrationBean.class).getFilter();
      mvc = MockMvcBuilders.standaloneSetup(new ModelAdminController(jdbc, ""))
          .setControllerAdvice(new ModelAdminErrorHandler())
          .addFilters(cors, new AdminAuthFilter(auth)).build();
    }
  }

  @Test void anonymousReadAndWriteDoNotReachDatabase() throws Exception {
    mvc.perform(get("/api/admin/models")).andExpect(status().isUnauthorized());
    mvc.perform(put("/api/admin/models/configurations/example").contentType("application/json").content("{}"))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc);
  }

  @Test void invalidTokenCannotReadConfiguration() throws Exception {
    when(auth.require("expired")).thenThrow(new AdminAuthService.UnauthorizedException());
    mvc.perform(get("/api/admin/models").header("Authorization", "Bearer expired"))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc);
  }

  @Test void validTokenReturnsJsonRows() throws Exception {
    when(jdbc.queryForList(anyString())).thenReturn(List.of(Map.of("model_code", "example", "credential_configured", true)));
    mvc.perform(get("/api/admin/models").header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$[0].model_code").value("example"))
        .andExpect(jsonPath("$[0].credential_configured").value(true))
        .andExpect(jsonPath("$[0].apiKey").doesNotExist());
    verify(auth).require("valid");
  }

  @Test void incompleteFormReturnsSafeValidationMessage() throws Exception {
    mvc.perform(put("/api/admin/models/configurations/example").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"));
    verifyNoInteractions(jdbc);
  }

  @Test void malformedSecretFieldDoesNotLeakJsonOrException() throws Exception {
    var response = mvc.perform(put("/api/admin/models/configurations/example").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{\"primary\":{\"apiKey\":{\"secret\":\"must-not-echo\"}}}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"))
        .andReturn().getResponse().getContentAsString();
    assertFalse(response.contains("must-not-echo"));
    assertFalse(response.contains("Exception"));
    verifyNoInteractions(jdbc);
  }

  @Test void invalidEndpointIdentifierHasSafeError() throws Exception {
    mvc.perform(patch("/api/admin/models/endpoints/not-a-uuid").header("Authorization", "Bearer valid")
        .contentType("application/json").content("{\"enabled\":true}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"));
    verifyNoInteractions(jdbc);
  }

  @Test void databaseFailureDoesNotExposeConnectionOrCredentialValues() throws Exception {
    when(jdbc.queryForList(anyString())).thenThrow(new DataAccessResourceFailureException("secret-host and encrypted-secret"));
    String response = mvc.perform(get("/api/admin/models").header("Authorization", "Bearer valid"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_UNAVAILABLE"))
        .andReturn().getResponse().getContentAsString();
    assertFalse(response.contains("secret-host"));
    assertFalse(response.contains("encrypted-secret"));
  }

  @Test void adminOriginCanPreflightAtomicSaveAndToggleWithoutToken() throws Exception {
    for (String method : List.of("PUT", "PATCH", "DELETE")) {
      mvc.perform(options("/api/admin/models/configurations/example")
          .header("Origin", "http://127.0.0.1:5174").header("Access-Control-Request-Method", method)
          .header("Access-Control-Request-Headers", "authorization,content-type"))
          .andExpect(status().isOk())
          .andExpect(header().string("Access-Control-Allow-Origin", "http://127.0.0.1:5174"));
    }
    verifyNoInteractions(auth, jdbc);
  }

  @Test void adminOriginDeletePassesCorsThenStillRequiresAuthentication() throws Exception {
    mvc.perform(delete("/api/admin/generation/inspirations/00000000-0000-0000-0000-000000000001")
        .header("Origin", "http://127.0.0.1:5174"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string("Access-Control-Allow-Origin", "http://127.0.0.1:5174"));
    verifyNoInteractions(auth, jdbc);
  }

  @Test void untrustedOriginCannotPreflight() throws Exception {
    mvc.perform(options("/api/admin/models/configurations/example")
        .header("Origin", "https://untrusted.invalid").header("Access-Control-Request-Method", "PUT"))
        .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    verifyNoInteractions(auth, jdbc);
  }
}
