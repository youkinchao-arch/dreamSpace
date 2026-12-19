package com.dreamspace.admin.operations;

import com.dreamspace.admin.auth.*;
import com.dreamspace.shared.storage.*;
import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PostgresBackupHttpTest {
  @TempDir Path temp;
  private JdbcTemplate jdbc;
  private ObjectStorage storage;
  private AdminAuthService auth;
  private MockMvc mvc;
  private static final String PATH = "/api/admin/operations/postgres-backup-diagnostics";

  @BeforeEach void setup() {
    jdbc = mock(JdbcTemplate.class);
    storage = mock(ObjectStorage.class);
    auth = mock(AdminAuthService.class);
    mvc = MockMvcBuilders.standaloneSetup(new OperationsAdminController(jdbc, null, 60,
        new StorageProperties("local", "", "", ""), storage, temp.toString(), "dreamspace_dev"))
        .setControllerAdvice(new AdminAuthErrorHandler()).addFilters(new AdminAuthFilter(auth)).build();
  }

  @Test void anonymousIsRejected() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void missingPermissionIsRejected() throws Exception {
    when(auth.require("limited")).thenReturn(new AdminAuthService.Session("reader", Instant.now().plusSeconds(60), new String[]{"generation.read"}));
    mvc.perform(get(PATH).header("Authorization", "Bearer limited")).andExpect(status().isForbidden());
    verifyNoInteractions(jdbc, storage);
  }

  @Test void operationsReaderCanInspectWithoutDatabaseOrObjectStorageCalls() throws Exception {
    when(auth.require("valid")).thenReturn(new AdminAuthService.Session("reader", Instant.now().plusSeconds(60), new String[]{"operations.read"}));
    mvc.perform(get(PATH).header("Authorization", "Bearer valid"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.readOnly").value(true))
        .andExpect(jsonPath("$.archiveCount").value(0)).andExpect(jsonPath("$.status").value("warning"))
        .andExpect(jsonPath("$.restoreVerification").value("not_recorded"));
    verifyNoInteractions(jdbc, storage);
  }
}
