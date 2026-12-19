package com.dreamspace.admin.operations;

import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OperationsAdminControllerTest {
  @Test void disabledEndpointIsNotReportedAsRuntimeIncident() {
    assertFalse(OperationsAdminController.endpointNeedsAttention(Map.of("enabled", false, "health_status", "unknown")));
    assertFalse(OperationsAdminController.endpointNeedsAttention(Map.of("enabled", false, "health_status", "unhealthy")));
    assertTrue(OperationsAdminController.endpointNeedsAttention(Map.of("enabled", true, "health_status", "unknown")));
    assertTrue(OperationsAdminController.endpointNeedsAttention(Map.of("enabled", true, "health_status", "unhealthy")));
    assertFalse(OperationsAdminController.endpointNeedsAttention(Map.of("enabled", true, "health_status", "healthy")));
  }

  @Test void alertsRefreshPersistsDependencyAlertWhenRedisClientIsUnavailable() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    when(jdbc.query(anyString(), any(Object[].class), any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenAnswer(inv -> null);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    when(jdbc.queryForList(anyString())).thenReturn(List.of());

    Map<String,Object> result = new OperationsAdminController(jdbc).alerts("active");

    assertEquals(1, result.get("activeCount"));
    assertTrue(result.containsKey("alerts"));
    assertTrue(mockingDetails(jdbc).getInvocations().stream()
        .filter(invocation -> invocation.getMethod().getName().equals("update"))
        .noneMatch(invocation -> String.valueOf(invocation.getArguments()[0]).contains("operations_alerts")));
  }

  @Test void alertsRejectsUnknownStatusBeforeQuerying() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> new OperationsAdminController(jdbc).alerts("pending"));
    verifyNoInteractions(jdbc);
  }

  @Test void monitorTrendAndErrorWindowsRejectUnsafeRanges() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    OperationsAdminController controller=new OperationsAdminController(jdbc);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.monitorTrends(0,"hour"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.monitorTrends(24,"minute"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->controller.monitorErrors(169));
    verifyNoInteractions(jdbc);
  }

  @Test void monitorSnapshotIncludesBoundedInstanceEvidence() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    when(jdbc.query(anyString(), any(Object[].class), any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenAnswer(inv -> null);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    OperationsAdminController controller=new OperationsAdminController(jdbc);
    InstanceMetricsCollector collector=new InstanceMetricsCollector();
    collector.sample();
    controller.setInstanceMetricsCollector(collector);
    Map<String,Object> result = controller.monitorSnapshot();
    Map<?,?> metrics = (Map<?,?>) result.get("instanceMetrics");
    assertEquals("available", metrics.get("status"));
    assertTrue(((Number) metrics.get("sampleCount")).intValue() >= 1);
    assertNotNull(((Map<?,?>) metrics.get("instance")).get("instanceId"));
  }

  @Test void monitorInstancesDegradesWhenOptionalHistoryTableIsUnavailable() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("missing optional table"));
    Map<String,Object> result = new OperationsAdminController(jdbc).monitorInstances();
    assertEquals("unavailable", result.get("status"));
    assertTrue(((List<?>) result.get("instances")).isEmpty());
  }

  @Test void monitorJobsSeparatesOptionalStorageFromInvalidQuery() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of("job_name","outbox-publisher","status","succeeded")));
    Map<String,Object> result=new OperationsAdminController(jdbc).monitorJobs(24,100);
    assertEquals("available",result.get("status"));
    assertEquals(1,((List<?>)result.get("jobs")).size());
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->new OperationsAdminController(jdbc).monitorJobs(169,100));
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("missing optional table"));
    assertEquals("unavailable",new OperationsAdminController(jdbc).monitorJobs(24,100).get("status"));
  }

  @Test void monitorLifecycleSeparatesOptionalStorageFromInvalidQuery() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of("to_status","running")));
    assertEquals("available",new OperationsAdminController(jdbc).monitorLifecycle(24,100).get("status"));
    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->new OperationsAdminController(jdbc).monitorLifecycle(0,100));
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("missing optional table"));
    assertEquals("unavailable",new OperationsAdminController(jdbc).monitorLifecycle(24,100).get("status"));
  }

  @Test void monitorSummarySeparatesMessagesTasksAndCompletedCalls() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    when(jdbc.queryForMap(anyString(), any(Object[].class))).thenReturn(Map.of("requests", 8L, "successes", 5L, "completed", 7L, "errors", 2L, "p95_ms", 4200.0));
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(6L, 6L, 5L);
    Map<String,Object> result = new OperationsAdminController(jdbc).monitorTrends(24, "hour");
    Map<?,?> summary = (Map<?,?>) result.get("summary");
    assertEquals(8L, summary.get("requests"));
    assertEquals(7L, summary.get("completed"));
    assertEquals(5L, summary.get("successes"));
    assertEquals(6L, summary.get("generationTasks"));
    assertEquals(6L, summary.get("outboxMessages"));
    assertEquals(5L, summary.get("inboxMessages"));
    assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(inv -> inv.getMethod().getName().equals("update")));
  }

  @Test void monitorTrendIncludesEmptyBucketsAndKeepsLatencyNullWhenThereAreNoSamples() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    when(jdbc.queryForMap(anyString(), any(Object[].class))).thenReturn(Map.of("requests", 0L, "errors", 0L, "successes", 0L, "completed", 0L));
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L, 0L, 0L);
    new OperationsAdminController(jdbc).monitorTrends(6,"hour");
    var sql=org.mockito.ArgumentCaptor.forClass(String.class);
    verify(jdbc).queryForList(sql.capture(), any(Object[].class));
    assertTrue(sql.getValue().contains("generate_series"));
    assertTrue(sql.getValue().contains("from task_attempts") && sql.getValue().contains("left join attempts"));
    assertTrue(sql.getValue().contains("p95_ms"));
  }

  @Test void errorBreakdownExcludesSuccessfulAndUnfinishedCalls() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    new OperationsAdminController(jdbc).monitorErrors(24);
    verify(jdbc).queryForList(contains("and (error_type is not null or response_status>=400)"), any(Object[].class));
  }

  @Test void scheduledAlertRefreshOnlyPersistsOperationalAlerts() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    when(jdbc.query(anyString(), any(Object[].class), any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenAnswer(inv -> null);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    when(jdbc.queryForList(anyString())).thenReturn(List.of());

    new OperationsAdminController(jdbc).refreshAlertsScheduled();

    List<String> updateSql = mockingDetails(jdbc).getInvocations().stream()
        .filter(invocation -> invocation.getMethod().getName().equals("update"))
        .map(invocation -> String.valueOf(invocation.getArguments()[0]).toLowerCase())
        .toList();
    assertTrue(updateSql.stream().anyMatch(sql -> sql.contains("insert into operations_alerts")));
    assertTrue(updateSql.stream().anyMatch(sql -> sql.contains("operations_alerts set status='resolved'")));
    assertTrue(updateSql.stream().allMatch(sql -> !sql.contains("generation_tasks")
        && !sql.contains("generation_assets")
        && !sql.contains("credit_transactions")
        && !sql.contains("credit_grants")
        && !sql.contains("outbox_events")
        && !sql.contains("inbox_events")));
    assertTrue(updateSql.stream().noneMatch(sql -> sql.contains("notification_epoch")),
        "a pre-V31 schema must keep using the legacy alert upsert");
  }

  @Test void reconciliationUsesGrantEntriesAndFlagsUnappliedAdjustments() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
        .thenReturn(100L) // today's recharge transactions
        .thenReturn(50L)  // today's authoritative grants
        .thenReturn(10L)  // today's charges
        .thenReturn(0L)   // today's completed refunds
        .thenReturn(0L)   // outstanding refund holds
        .thenReturn(140L) // actual account balance including holds
        .thenReturn(100L) // yesterday's ending balance
        .thenReturn(5L);  // adjustment/refund rows without grant/account movement

    Map<String,Object> result = new OperationsAdminController(jdbc).reconciliation();

    assertEquals(100L, result.get("todayRechargePoints"));
    assertEquals(50L, result.get("todayGrantedPoints"));
    assertEquals(140L, result.get("expectedEndingPoints"));
    assertEquals(140L, result.get("todayEndingPoints"));
    assertEquals(5L, result.get("unreconciledAdjustmentRefundPoints"));
    assertEquals(false, result.get("balanced"));
  }

  @Test void reconciliationDetailsReturnsLedgerEvidenceAndFlagsOrphanMovements() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID user = UUID.randomUUID();
    UUID task = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), any(Object[].class)))
        .thenReturn(List.of(
            Map.of("id", UUID.randomUUID(), "user_id", user, "email", "u@example.com", "task_id", task,
              "type", "refund", "points", 10L, "reconciled", false, "unreconciled_reason", "no matching credit grant")))
        .thenReturn(List.of(Map.of("id", UUID.randomUUID(), "user_id", user, "email", "u@example.com", "source", "admin_recharge", "granted_points", 20L, "consumed_points", 0L)))
        .thenReturn(List.of(Map.of("task_id", task, "user_id", user, "email", "u@example.com", "status", "succeeded", "image_count", 1, "actual_asset_count", 1L)))
        .thenReturn(List.of(Map.of("user_id", user, "email", "u@example.com", "actual_points", 10L, "expected_points", 20L)));

    Map<String,Object> result = new OperationsAdminController(jdbc).reconciliationDetails("2026-09-27", user.toString(), task.toString());

    assertEquals("2026-09-27", result.get("date"));
    assertEquals(1, ((List<?>) result.get("transactions")).size());
    assertEquals(1, ((List<?>) result.get("unreconciledMovements")).size());
    Map<?,?> difference = (Map<?,?>) ((List<?>) result.get("balanceDifferences")).get(0);
    assertEquals(-10L, difference.get("difference"));
    assertEquals(false, difference.get("balanced"));
  }

  @Test void reconciliationDetailsRejectsInvalidFilterDateBeforeQuerying() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    assertThrows(org.springframework.web.server.ResponseStatusException.class,
        () -> new OperationsAdminController(jdbc).reconciliationDetails("2026/09/27", null, null));
    verifyNoInteractions(jdbc);
  }

  @Test void runtimeHealthIsHealthyWhenQueuesAndEventsAreClear() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    when(jdbc.query(anyString(), any(Object[].class), any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenAnswer(inv -> null);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    Map<String,Object> result = new OperationsAdminController(jdbc).runtimeHealth();
    assertEquals("warning", result.get("status"));
    assertEquals(0L, ((Map<?,?>) result.get("queue")).get("staleRunning"));
    Map<?,?> consistency = (Map<?,?>) result.get("generationConsistency");
    assertEquals(0L, consistency.get("recentMismatchCount"));
    assertEquals("healthy", consistency.get("status"));
    assertEquals(24, consistency.get("windowHours"));
  }

  @Test void runtimeHealthMarksGenerationResultMismatchCritical() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
    when(jdbc.queryForObject(contains("a.upstream_image_count > t.image_count"), eq(Long.class), any(Object[].class))).thenReturn(1L);
    when(jdbc.query(anyString(), any(Object[].class), any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenAnswer(inv -> null);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    when(jdbc.queryForList(anyString())).thenReturn(List.of());

    Map<String,Object> result = new OperationsAdminController(jdbc).runtimeHealth();

    assertEquals("critical", result.get("status"));
    Map<?,?> consistency = (Map<?,?>) result.get("generationConsistency");
    assertEquals(1L, consistency.get("upstreamOverResults24h"));
    assertEquals(1L, consistency.get("recentMismatchCount"));
  }

  @Test void runtimeHealthMarksStaleRunningAndFailedEventsCritical() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
        .thenReturn(2L) // queued
        .thenReturn(3L) // running
        .thenReturn(0L) // reconciliation required
        .thenReturn(1L) // stale running
        .thenReturn(4L) // unpublished outbox
        .thenReturn(1L) // failed outbox
        .thenReturn(2L) // pending inbox
        .thenReturn(1L) // failed inbox
        .thenReturn(5L); // recent failures
    when(jdbc.query(anyString(), any(Object[].class), any(org.springframework.jdbc.core.ResultSetExtractor.class))).thenAnswer(inv -> null);
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    Map<String,Object> result = new OperationsAdminController(jdbc).runtimeHealth();
    assertEquals("critical", result.get("status"));
    assertEquals(1L, ((Map<?,?>) result.get("queue")).get("staleRunning"));
    assertEquals(1L, ((Map<?,?>) result.get("outbox")).get("failed"));
  }

  @Test void runtimeHealthReturnsSafeCriticalSnapshotWhenDatabaseUnavailable() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
        .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("secret should not escape"));
    Map<String,Object> result = new OperationsAdminController(jdbc).runtimeHealth();
    assertEquals("critical", result.get("status"));
    assertFalse(result.toString().contains("secret"));
  }
}
