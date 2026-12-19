package com.dreamspace.admin.dashboard;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.List;
import java.util.Map;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.admin.models.ModelAdminErrorHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class DashboardAdminControllerTest {
  private JdbcTemplate jdbc;
  private MockMvc mvc;

  @BeforeEach void setUp() {
    jdbc = mock(JdbcTemplate.class);
    AdminAuthService auth = mock(AdminAuthService.class);
    mvc = MockMvcBuilders.standaloneSetup(new DashboardAdminController(jdbc))
        .setControllerAdvice(new ModelAdminErrorHandler()).addFilters(new AdminAuthFilter(auth)).build();
  }

  @Test void invalidDateRangeIsRejectedBeforeAggregation() throws Exception {
    mvc.perform(get("/api/admin/dashboard/summary?from=2026-11-24&to=2026-11-23").header("Authorization", "Bearer ok"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"));
    verifyNoInteractions(jdbc);
  }

  @Test void detailsRejectsInvalidMetricAndUserBeforeQuerying() throws Exception {
    mvc.perform(get("/api/admin/dashboard/details?metric=unknown").header("Authorization", "Bearer ok"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"));
    mvc.perform(get("/api/admin/dashboard/details?userId=bad").header("Authorization", "Bearer ok"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MODEL_CONFIGURATION_ERROR"));
    verifyNoInteractions(jdbc);
  }

  @Test void detailsCountAndRowsUseTheSameBillableApprovedTaskSet() {
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    Map<String,Object> result = new DashboardAdminController(jdbc).details("success_images","2026-11-20","2026-11-20",null,1,20);
    assertEquals(0L,result.get("total"));
    var sql = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForList(sql.capture(), any(Object[].class));
    assertTrue(sql.getValue().contains("exists(select 1 from generation_assets"));
    var countSql = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForObject(countSql.capture(), eq(Long.class), any(Object[].class));
    assertTrue(countSql.getValue().contains("exists(select 1 from generation_assets"));
    assertTrue(countSql.getValue().contains("from charge_by_task cbt"));
  }

  @Test void dateRangesAreBoundedAndFutureQueriesAreClampedBeforeAggregation() throws Exception {
    mvc.perform(get("/api/admin/dashboard/summary?from=2025-11-23&to=2026-11-24").header("Authorization", "Bearer ok"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(jdbc);
  }
}
