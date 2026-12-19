package com.dreamspace.admin.users;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.admin.models.ModelAdminErrorHandler;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class UserAdminControllerTest {
  JdbcTemplate jdbc; AdminAuthService auth; MockMvc mvc;
  @BeforeEach void setup(){ jdbc=mock(JdbcTemplate.class); auth=mock(AdminAuthService.class); mvc=MockMvcBuilders.standaloneSetup(new UserAdminController(jdbc)).setControllerAdvice(new ModelAdminErrorHandler()).addFilters(new AdminAuthFilter(auth)).build(); }
  @Test void anonymousCannotList(){ try { mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized()); } catch(Exception e){ throw new AssertionError(e); } verifyNoInteractions(jdbc); }
  @Test void listReturnsSafeRows() throws Exception { when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of("id","u1","email","a@example.com","status","active","available_points",5,"frozen_points",0,"generation_count",2))); mvc.perform(get("/api/admin/users").header("Authorization","Bearer ok")).andExpect(status().isOk()).andExpect(jsonPath("$[0].email").value("a@example.com")); }
  @Test void invalidCreateDoesNotTouchDb() throws Exception { mvc.perform(post("/api/admin/users").header("Authorization","Bearer ok").contentType("application/json").content("{\"email\":\"bad\"}" )).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR")); verifyNoInteractions(jdbc); }
  @Test void pageRejectsUnboundedPageSizeBeforeQuery() throws Exception { mvc.perform(get("/api/admin/users/page?pageSize=101").header("Authorization","Bearer ok")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR")); verifyNoInteractions(jdbc); }
  @Test void pageRejectsInvalidRegistrationDateBeforeQuery() throws Exception { mvc.perform(get("/api/admin/users/page?from=2026-02-31").header("Authorization","Bearer ok")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR")); verifyNoInteractions(jdbc); }
  @Test void exportReturnsBoundedCsvAndEscapesFormulaValues() throws Exception {
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of(
        "id", "u1", "email", "=formula@example.com", "status", "active", "available_points", 5,
        "frozen_points", 0, "generation_count", 2, "approved_image_count", 1, "created_at", "2026-11-24T00:00:00Z")));
    mvc.perform(get("/api/admin/users/export?page=1&pageSize=20").header("Authorization","Bearer ok"))
        .andExpect(status().isOk()).andExpect(header().string("Content-Type", org.hamcrest.Matchers.containsString("text/csv")))
        .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("dream-space-users.csv")))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("'=formula@example.com")));
  }
  @Test void databaseFailureIsSafe() throws Exception { when(jdbc.queryForList(anyString(), any(Object[].class))).thenThrow(new DataAccessResourceFailureException("password_hash secret-host")); mvc.perform(get("/api/admin/users").header("Authorization","Bearer ok")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_UNAVAILABLE")); }
}
