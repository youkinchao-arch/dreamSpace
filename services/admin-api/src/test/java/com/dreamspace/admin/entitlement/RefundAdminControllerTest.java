package com.dreamspace.admin.entitlement;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.admin.models.ModelAdminErrorHandler;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RefundAdminControllerTest {
  JdbcTemplate jdbc; AdminAuthService auth; MockMvc mvc; UUID user = UUID.randomUUID();
  @BeforeEach void setup() {
    jdbc = mock(JdbcTemplate.class); when(jdbc.getDataSource()).thenReturn(mock(DataSource.class));
    auth = mock(AdminAuthService.class);
    mvc = MockMvcBuilders.standaloneSetup(new RefundAdminController(jdbc))
        .setControllerAdvice(new ModelAdminErrorHandler()).addFilters(new AdminAuthFilter(auth)).build();
  }
  @Test void anonymousRequestRejected() throws Exception {
    mvc.perform(post("/api/admin/refunds").contentType("application/json").content("{}"))
        .andExpect(status().isUnauthorized()); verifyNoInteractions(jdbc);
  }
  @Test void invalidRequestReturnsSafe400() throws Exception {
    mvc.perform(post("/api/admin/refunds").header("Authorization","Bearer ok")
        .contentType("application/json").content("{\"externalOrderNo\":\"\",\"userId\":\""+user+"\",\"idempotencyKey\":\"x\"}"))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("退款订单参数无效"));
    verifyNoInteractions(jdbc);
  }
  @Test void idempotencyReturnsExistingOrder() throws Exception {
    Map<String,Object> row = Map.of("external_order_no","O1","user_id",user,"status","requested");
    when(jdbc.queryForList(anyString(), eq("idem"))).thenReturn(List.of(row));
    mvc.perform(post("/api/admin/refunds").header("Authorization","Bearer ok").contentType("application/json")
        .content("{\"externalOrderNo\":\"O1\",\"userId\":\""+user+"\",\"idempotencyKey\":\"idem\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.external_order_no").value("O1"));
  }
  @Test void negativeCompletionPointsReturns400() throws Exception {
    mvc.perform(post("/api/admin/refunds/O1/complete").header("Authorization","Bearer ok").contentType("application/json")
        .content("{\"status\":\"completed\",\"refundPoints\":-1}"))
        .andExpect(status().isBadRequest()); verifyNoInteractions(jdbc);
  }
}
