package com.dreamspace.admin.entitlement;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.Comparator;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated PostgreSQL verification of refund completion and retry idempotency. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RefundLedgerPostgresTest {
  private JdbcTemplate jdbc;
  private JdbcTemplate root;
  private String schema;
  private boolean schemaCreated;

  @BeforeAll void database() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
    schema = "ds_refund_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    schemaCreated = true;
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password));
    Path migrations = projectRoot().resolve("database/migrations");
    try (var paths = Files.list(migrations)) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".sql"))
          .sorted(Comparator.comparingInt(RefundLedgerPostgresTest::migrationNumber).thenComparing(Path::toString)).toList()) {
        jdbc.execute(Files.readString(path).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
      }
    }
  }


  private static int migrationNumber(Path path) {
    String name = path.getFileName().toString();
    int end = name.indexOf("__");
    return Integer.parseInt(name.substring(1, end));
  }

  private static Path projectRoot() {
    Path p = Path.of(System.getProperty("ds.projectRoot", System.getProperty("user.dir"))).toAbsolutePath();
    while (p != null && !Files.isDirectory(p.resolve("database/migrations"))) p = p.getParent();
    if (p == null) throw new IllegalStateException("database/migrations not found");
    return p;
  }

  @AfterAll void cleanup() {
    if (schemaCreated && root != null && schema != null && schema.matches("ds_refund_test_[0-9a-f]{32}"))
      root.execute("drop schema " + schema + " cascade");
  }

  @Test void completionCreditsAccountAndRetryDoesNotDuplicate() {
    UUID user = UUID.randomUUID();
    UUID order = UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,?)", user, "refund-" + user + "@example.test", "hash");
    jdbc.update("insert into credit_accounts(user_id,available_points,frozen_points) values(?,?,0)", user, 10);
    jdbc.update("insert into refund_orders(id,external_order_no,user_id,refund_points,status,reason,idempotency_key) values(?,?,?,0,'requested','initial','idem-" + order + "')",
        order, "ORDER-" + order, user);

    RefundAdminController controller = new RefundAdminController(jdbc);
    String orderNo = "ORDER-" + order;
    var first = controller.complete(orderNo, new RefundAdminController.CompleteRequest("completed", 25L, "approved"));
    var second = controller.complete(orderNo, new RefundAdminController.CompleteRequest("completed", 25L, "retry"));

    assertEquals("completed", first.get("status"));
    assertEquals("completed", second.get("status"));
    assertEquals(35L, jdbc.queryForObject("select available_points from credit_accounts where user_id=?", Long.class, user));
    assertEquals(1L, jdbc.queryForObject("select count(*) from credit_transactions where idempotency_key=?", Long.class, "refund:" + orderNo));
    assertEquals(25L, jdbc.queryForObject("select points from credit_transactions where idempotency_key=?", Long.class, "refund:" + orderNo));
    assertEquals(1L, jdbc.queryForObject("select count(*) from credit_grants where source='refund' and source_transaction_id=(select id from credit_transactions where idempotency_key=?)", Long.class, "refund:" + orderNo));
  }
}
