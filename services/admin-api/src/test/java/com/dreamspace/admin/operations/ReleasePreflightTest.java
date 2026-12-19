package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ReleasePreflightTest {
  @Test void reportsReadOnlyAndNeverClaimsRollbackVerified() throws Exception {
    Path root = Files.createTempDirectory("release-preflight");
    Files.createDirectories(root.resolve("database/migrations"));
    Files.writeString(root.resolve("database/migrations/V1__baseline.sql"), "select 1;");
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("history_present", false));
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    assertEquals(true, result.get("readOnly"));
    assertEquals(false, result.get("rollbackVerified"));
    assertEquals("critical", result.get("status"));
    verify(jdbc).queryForMap(anyString());
    verifyNoMoreInteractions(jdbc);
  }

  @Test void mismatchedManifestIsBlocking() throws Exception {
    Path root = Files.createTempDirectory("release-preflight-manifest");
    Files.createDirectories(root.resolve(".runtime"));
    Path artifact = root.resolve("artifact.txt");
    Files.writeString(artifact, "current");
    Files.writeString(root.resolve(".runtime/release-manifest.json"), "{\"schema\":1,\"releaseId\":\"20261002T000000Z\",\"artifacts\":[{\"path\":\"artifact.txt\",\"sizeBytes\":7,\"sha256\":\"0000000000000000000000000000000000000000000000000000000000000000\"}]}");
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("history_present", false));
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    assertEquals("critical", result.get("status"));
    assertTrue(String.valueOf(result.get("checks")).contains("发布清单与当前产物不一致"));
  }

  @Test void missingMigrationDirectoryIsCritical() throws Exception {
    Path root = Files.createTempDirectory("release-preflight-missing");
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    assertEquals("critical", result.get("status"));
    verifyNoInteractions(jdbc);
  }
  @Test void matchingMigrationManifestIsReportedAsVerifiedSourceEvidence() throws Exception {
    Path root = Files.createTempDirectory("release-preflight-migration-manifest");
    Path migrations = Files.createDirectories(root.resolve("database/migrations"));
    Path migration = migrations.resolve("V1__baseline.sql");
    Files.writeString(migration, "select 1;\n");
    String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(migration)));
    Files.createDirectories(root.resolve(".runtime"));
    Files.writeString(root.resolve(".runtime/migration-manifest.json"), """
        {"schema":1,"migrations":[{"path":"database/migrations/V1__baseline.sql","sizeBytes":10,"sha256":"%s"}]}
        """.formatted(hash));
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("history_present", false));
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    assertTrue(String.valueOf(result.get("checks")).contains("迁移清单已核对"));
  }

  @Test void missingWebhookSchemaIsExplicitlyReportedWithoutBlockingReadOnlyPreflight() throws Exception {
    Path root = Files.createTempDirectory("release-preflight-webhook-missing");
    Files.createDirectories(root.resolve("database/migrations"));
    Files.writeString(root.resolve("database/migrations/V1__baseline.sql"), "select 1;");
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("history_present", false));
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    String checks = String.valueOf(result.get("checks"));
    assertTrue(checks.contains("Webhook 告警投递表结构尚未就绪"));
    assertTrue(checks.contains("需要执行 V31"));
    assertEquals("critical", result.get("status"));
    verify(jdbc).queryForMap(argThat(sql -> sql.contains("operations_alert_epoch_present")
        && sql.contains("operations_alert_deliveries_present")));
  }

  @Test void readyWebhookSchemaIsReportedInMigrationEvidence() throws Exception {
    Path root = Files.createTempDirectory("release-preflight-webhook-ready");
    Files.createDirectories(root.resolve("database/migrations"));
    Files.writeString(root.resolve("database/migrations/V1__baseline.sql"), "select 1;");
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of(
        "history_present", true,
        "operations_alert_epoch_present", true,
        "operations_alert_deliveries_present", true));
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    assertTrue(String.valueOf(result.get("checks")).contains("Webhook 告警投递表结构已存在"));
  }

  @Test void changedMigrationIsBlockingWhenManifestDoesNotMatch() throws Exception {
    Path root = Files.createTempDirectory("release-preflight-migration-mismatch");
    Path migrations = Files.createDirectories(root.resolve("database/migrations"));
    Files.writeString(migrations.resolve("V1__baseline.sql"), "changed;\n");
    Files.createDirectories(root.resolve(".runtime"));
    Files.writeString(root.resolve(".runtime/migration-manifest.json"), """
        {"schema":1,"migrations":[{"path":"database/migrations/V1__baseline.sql","sizeBytes":9,"sha256":"0000000000000000000000000000000000000000000000000000000000000000"}]}
        """);
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForMap(anyString())).thenReturn(Map.of("history_present", false));
    Map<String,Object> result = new ReleasePreflight(root).snapshot(jdbc);
    assertEquals("critical", result.get("status"));
    assertTrue(String.valueOf(result.get("checks")).contains("迁移清单不可读取或与当前 SQL 文件不一致"));
  }

}
