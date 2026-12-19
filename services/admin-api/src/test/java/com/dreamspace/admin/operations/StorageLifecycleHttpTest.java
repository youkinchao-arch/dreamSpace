package com.dreamspace.admin.operations;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.admin.auth.AdminAuthErrorHandler;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.storage.StorageProperties;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class StorageLifecycleHttpTest {
  private static final String PATH = "/api/admin/operations/storage-lifecycle-diagnostics";
  private JdbcTemplate jdbc;
  private ObjectStorage storage;
  private AdminAuthService auth;
  private MockMvc mvc;

  @BeforeEach void setup() {
    jdbc = mock(JdbcTemplate.class);
    storage = mock(ObjectStorage.class);
    auth = mock(AdminAuthService.class);
    mvc = MockMvcBuilders.standaloneSetup(new OperationsAdminController(jdbc, null, 60,
        new StorageProperties("s3", "", "test", ""), storage))
        .setControllerAdvice(new AdminAuthErrorHandler())
        .addFilters(new AdminAuthFilter(auth)).build();
  }

  @Test void anonymousCannotQueryInventory() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void missingOperationsPermissionCannotQueryInventory() throws Exception {
    when(auth.require("limited")).thenReturn(new AdminAuthService.Session("reader", Instant.now().plusSeconds(60), new String[]{"generation.read"}));
    mvc.perform(get(PATH).header("Authorization", "Bearer limited")).andExpect(status().isForbidden());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void authorizedInventoryUsesSingleSelectAndNoObjectStorage() throws Exception {
    when(auth.require("valid")).thenReturn(new AdminAuthService.Session("reader", Instant.now().plusSeconds(60), new String[]{"operations.read"}));
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("total_assets",195L, "expired_assets",0L,
        "expiring_within_7_days",0L,"long_retention_assets",195L));
    mvc.perform(get(PATH).header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.totalAssets").value(195))
        .andExpect(jsonPath("$.expiredAssets").value(0)).andExpect(jsonPath("$.longRetentionAssets").value(195))
        .andExpect(jsonPath("$.readOnly").value(true)).andExpect(jsonPath("$.oldestExpiredAt").isEmpty());
    verify(jdbc).queryForMap(argThat(sql -> sql.stripLeading().startsWith("select ") && sql.contains("from generation_assets")));
    verifyNoMoreInteractions(jdbc);
    verifyNoInteractions(storage);
  }

  @Test void queryFailureIsNotReportedAsEmptyHealthyInventory() throws Exception {
    when(auth.require("valid")).thenReturn(new AdminAuthService.Session("reader", Instant.now().plusSeconds(60), new String[]{"operations.read"}));
    when(jdbc.queryForMap(anyString())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("private database details"));
    mvc.perform(get(PATH).header("Authorization", "Bearer valid"))
        .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.totalAssets").doesNotExist())
        .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private database details"))));
    verifyNoInteractions(storage);
  }
}
