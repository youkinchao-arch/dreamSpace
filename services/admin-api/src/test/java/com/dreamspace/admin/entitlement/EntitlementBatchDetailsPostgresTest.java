package com.dreamspace.admin.entitlement;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Verifies the real batch-detail SQL in an isolated PostgreSQL schema. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
class EntitlementBatchDetailsPostgresTest {
  private JdbcTemplate root, jdbc;
  private String schema;
  private EntitlementAdminController controller;

  @BeforeEach void setup() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
    schema = "ds_codes_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
    Path migrations = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    while (!Files.isDirectory(migrations.resolve("database/migrations"))) migrations = migrations.getParent();
    try (var paths = Files.list(migrations.resolve("database/migrations"))) {
      for (Path p : paths.filter(p -> p.toString().endsWith(".sql"))
          .sorted(java.util.Comparator.comparingInt(EntitlementBatchDetailsPostgresTest::migrationNumber).thenComparing(Path::toString)).toList())
        jdbc.execute(Files.readString(p).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
    }
    controller = new EntitlementAdminController(jdbc);
  }

  private static int migrationNumber(Path path) {
    String name = path.getFileName().toString();
    return Integer.parseInt(name.substring(1, name.indexOf("__")));
  }

  @AfterEach void cleanup() { if (schema != null && schema.matches("ds_codes_test_[0-9a-f]{32}")) root.execute("drop schema " + schema + " cascade"); }

  @Test void detailsIncludeStatusesAndRedeemerButNeverPlaintextOrOtherBatch() {
    UUID plan = jdbc.queryForObject("select pv.id from plan_versions pv join plans p on p.id=pv.plan_id where p.code='PLAN_10'", UUID.class);
    UUID user = jdbc.queryForObject("insert into users(email,password_hash) values(?,?) returning id", UUID.class, "detail-test@dream.local", "not-used");
    UUID batch = jdbc.queryForObject("insert into redemption_batches(plan_version_id,batch_no,quantity) values(?,?,3) returning id", UUID.class, plan, "TEST-BATCH");
    UUID other = jdbc.queryForObject("insert into redemption_batches(plan_version_id,batch_no,quantity) values(?,?,1) returning id", UUID.class, plan, "OTHER-BATCH");
    UUID available = code(batch, plan, "plain-available", "available");
    UUID allocated = code(batch, plan, "plain-allocated", "allocated");
    UUID redeemed = code(batch, plan, "plain-redeemed", "redeemed");
    code(other, plan, "other-secret", "available");
    UUID subscription = jdbc.queryForObject("insert into subscriptions(user_id,plan_version_id,plan_code_snapshot,price_cents,granted_points,expires_at,status) select ?,id, 'PLAN_10', price_cents, grant_points, TIMESTAMPTZ '2099-12-31 23:59:59+08', 'active' from plan_versions where id=? returning id", UUID.class, user, plan);
    jdbc.update("insert into redemption_records(code_id,user_id,subscription_id,redeemed_at) values(?,?,?,now())", redeemed, user, subscription);
    var rows = controller.batchDetails(batch);
    assertEquals(3, rows.size());
    assertEquals(java.util.Set.of("available", "allocated", "redeemed"), rows.stream().map(r -> r.get("status")).collect(java.util.stream.Collectors.toSet()));
    assertTrue(rows.stream().allMatch(r -> "DS-********".equals(r.get("code_mask"))));
    assertTrue(rows.stream().noneMatch(r -> r.toString().contains("plain-") || r.toString().contains("other-secret")));
    assertTrue(rows.stream().anyMatch(r -> r.get("redeemed_email") != null));
  }

  private UUID code(UUID batch, UUID plan, String secret, String status) {
    return jdbc.queryForObject("insert into redemption_codes(batch_id,plan_version_id,code_fingerprint,code_slow_hash,status) values(?,?,?,?,?) returning id", UUID.class, batch, plan, secret, secret, status);
  }
}
