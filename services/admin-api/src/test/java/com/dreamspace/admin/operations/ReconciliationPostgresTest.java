package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Schema-isolated PostgreSQL evidence test. It validates that a Shanghai-local
 * reconciliation day does not leak rows from either adjacent UTC instant.
 * It never uses the development schema and never calls an upstream provider.
 */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
class ReconciliationPostgresTest {
  private static JdbcTemplate root;
  private static JdbcTemplate jdbc;
  private static String schema;
  private static UUID user;
  private static UUID beforeTask;
  private static UUID startBoundaryTask;
  private static UUID inDayTask;
  private static UUID endBoundaryTask;

  @BeforeAll
  static void setup() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String username = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, username, password));
    schema = "ds_reconciliation_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, username, password));

    Path projectRoot = Path.of(System.getProperty("ds.projectRoot", System.getProperty("user.dir"))).toAbsolutePath();
    while (!Files.isDirectory(projectRoot.resolve("database/migrations"))) projectRoot = projectRoot.getParent();
    try (var paths = Files.list(projectRoot.resolve("database/migrations"))) {
      for (Path migration : paths.filter(p -> p.toString().endsWith(".sql"))
          .sorted(java.util.Comparator.comparingInt(p -> Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1))))
          .toList()) {
        jdbc.execute(Files.readString(migration).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
      }
    }

    user = UUID.randomUUID();
    beforeTask = UUID.randomUUID();
    startBoundaryTask = UUID.randomUUID();
    inDayTask = UUID.randomUUID();
    endBoundaryTask = UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,?)", user, user + "@test.invalid", "test");
    insertTask(beforeTask, "2026-09-26 15:59:59+00");
    insertTask(startBoundaryTask, "2026-09-26 16:00:00+00");
    insertTask(inDayTask, "2026-09-26 16:00:01+00");
    insertTask(endBoundaryTask, "2026-09-27 16:00:00+00");
    insertCharge(beforeTask, "before-day", "2026-09-26 15:59:59+00");
    insertCharge(startBoundaryTask, "start-boundary", "2026-09-26 16:00:00+00");
    insertCharge(inDayTask, "in-day", "2026-09-26 16:00:01+00");
    insertCharge(endBoundaryTask, "end-boundary", "2026-09-27 16:00:00+00");
  }

  private static void insertTask(UUID id, String createdAt) {
    jdbc.update("""
        insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,
          reserved_points,charged_points,created_at,updated_at)
        values(?,?,?,?,?,?,?,'succeeded',0,0,?::timestamptz,?::timestamptz)
        """, id, user, id.toString(), "test", "1:1", "2K", 1, createdAt, createdAt);
  }

  private static void insertCharge(UUID task, String key, String createdAt) {
    jdbc.update("""
        insert into credit_transactions(user_id,task_id,type,points,idempotency_key,created_at)
        values(?,?, 'charge', 1, ?, ?::timestamptz)
        """, user, task, key, createdAt);
  }

  @Test
  void rewardSpendingCountsAsUsageWithoutPurchaseRevenueAndRequiresEvidence() {
    UUID owner = UUID.randomUUID(), task = UUID.randomUUID(), award = UUID.randomUUID();
    UUID charge = UUID.randomUUID(), grant = UUID.randomUUID();
    String day = "2026-08-10";
    jdbc.update("insert into users(id,email,password_hash) values(?,?,?)",owner,owner+"@test.invalid","test");
    jdbc.update("insert into credit_accounts(user_id,available_points) values(?,10)",owner);
    jdbc.update("""
        insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,
          reserved_points,charged_points,created_at,updated_at)
        values(?,?,?,'test','1:1','2K',1,'succeeded',10,10,'2026-08-10 10:00+08','2026-08-10 10:01+08')
        """,task,owner,task.toString());
    jdbc.update("insert into generation_assets(task_id,asset_index,object_key,review_status) values(?,0,?,'approved')",task,"test/"+task);
    jdbc.update("""
        insert into credit_transactions(id,user_id,type,points,idempotency_key,created_at)
        values(?,?,'daily_checkin',20,'reward-checkin','2026-08-10 09:59+08')
        """,award,owner);
    jdbc.update("""
        insert into credit_grants(id,user_id,source,source_transaction_id,granted_points,consumed_points,created_at)
        values(?,?,'reward',?,20,10,'2026-08-10 09:59+08')
        """,grant,owner,award);
    var operations = new OperationsAdminController(jdbc);
    var missing = (List<?>) operations.reconciliationDetails(day,null,null).get("unreconciledMovements");
    assertEquals(1,missing.size());
    assertEquals("no matching reward and grant",((Map<?,?>)missing.getFirst()).get("unreconciled_reason"));
    jdbc.update("""
        insert into credit_rewards(user_id,kind,business_date,settings_revision,points,transaction_id,grant_id,created_at)
        values(?,'daily_checkin','2026-08-10',1,20,?,?,'2026-08-10 09:59+08')
        """,owner,award,grant);
    jdbc.update("""
        insert into credit_transactions(id,user_id,type,points,task_id,idempotency_key,created_at)
        values(?,?,'charge',10,?,'reward-charge','2026-08-10 10:01+08')
        """,charge,owner,task);
    jdbc.update("insert into credit_allocations(transaction_id,grant_id,points) values(?,?,10)",charge,grant);
    var evidence = operations.reconciliationDetails(day,null,null);
    assertEquals(List.of(),evidence.get("unreconciledMovements"));
    var balances = (List<?>) evidence.get("balanceDifferences");
    assertEquals(true, ((Map<?,?>)balances.getFirst()).get("balanced"));
    var summary = (Map<?,?>) new com.dreamspace.admin.dashboard.DashboardAdminController(jdbc).summary(day,day).get("summary");
    assertEquals(0,((Number)summary.get("revenue_cents")).longValue());
    assertEquals(10,((Number)summary.get("charged_points")).longValue());
    assertEquals(1,((Number)summary.get("success_images")).longValue());
  }

  @AfterAll
  static void cleanup() {
    if (root != null && schema != null && schema.matches("ds_reconciliation_test_[0-9a-f]{32}")) {
      root.execute("drop schema " + schema + " cascade");
    }
  }

  @Test
  void shanghaiBusinessDayIncludesOnlyRowsAfterUtcBoundary() {
    Map<String, Object> result = new OperationsAdminController(jdbc)
        .reconciliationDetails("2026-09-27", null, null);

    List<?> transactions = (List<?>) result.get("transactions");
    List<?> tasks = (List<?>) result.get("tasks");
    assertEquals(List.of(inDayTask, startBoundaryTask), transactions.stream()
        .map(row -> (UUID) ((Map<?, ?>) row).get("task_id")).toList());
    assertEquals(List.of(inDayTask, startBoundaryTask), tasks.stream()
        .map(row -> (UUID) ((Map<?, ?>) row).get("task_id")).toList());
  }

  @Test
  void nextShanghaiBusinessDayStartsAtThePreviousDayEndExclusively() {
    Map<String, Object> result = new OperationsAdminController(jdbc)
        .reconciliationDetails("2026-09-28", null, null);

    List<?> transactions = (List<?>) result.get("transactions");
    List<?> tasks = (List<?>) result.get("tasks");
    assertEquals(List.of(endBoundaryTask), transactions.stream()
        .map(row -> (UUID) ((Map<?, ?>) row).get("task_id")).toList());
    assertEquals(List.of(endBoundaryTask), tasks.stream()
        .map(row -> (UUID) ((Map<?, ?>) row).get("task_id")).toList());
  }

  @Test
  void previousShanghaiBusinessDayIncludesTheAdjacentEarlierInstant() {
    Map<String, Object> result = new OperationsAdminController(jdbc)
        .reconciliationDetails("2026-09-26", null, null);

    List<?> transactions = (List<?>) result.get("transactions");
    List<?> tasks = (List<?>) result.get("tasks");
    assertEquals(1, transactions.size());
    assertEquals(1, tasks.size());
    assertEquals(beforeTask, ((Map<?, ?>) transactions.getFirst()).get("task_id"));
    assertEquals(beforeTask, ((Map<?, ?>) tasks.getFirst()).get("task_id"));
  }
}
