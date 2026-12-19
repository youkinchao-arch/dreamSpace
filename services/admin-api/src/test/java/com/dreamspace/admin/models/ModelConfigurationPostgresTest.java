package com.dreamspace.admin.models;

import com.dreamspace.shared.security.CredentialCipher;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** Physical PostgreSQL, isolated schema; exercises real Spring @Transactional proxy and SQL. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ModelConfigurationPostgresTest {
  private static final String DEPLOYMENT_KEY = Base64.getEncoder().encodeToString(new byte[32]);
  private static final String PREVIOUS_KEY = Base64.getEncoder().encodeToString(new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
  private JdbcTemplate root, jdbc;
  private String schema;
  private boolean schemaCreated;
  private AnnotationConfigApplicationContext context;
  private ModelAdminController controller;

  @BeforeAll void database() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
    schema = "ds_models_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    schemaCreated = true;
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
    Path migrations = projectRoot().resolve("database/migrations");
    try (var paths = Files.list(migrations)) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".sql")).sorted(java.util.Comparator.comparingInt(p -> Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList()) {
        jdbc.execute(Files.readString(path).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
      }
    }
    context = new AnnotationConfigApplicationContext();
    context.registerBean(JdbcTemplate.class, () -> jdbc);
    context.register(Transactions.class);
    context.refresh();
    controller = context.getBean(ModelAdminController.class);
    assertTrue(org.springframework.aop.support.AopUtils.isAopProxy(controller));
  }

  private static Path projectRoot() {
    Path p = Path.of(System.getProperty("ds.projectRoot", System.getProperty("user.dir"))).toAbsolutePath();
    while (p != null && !Files.isDirectory(p.resolve("database/migrations"))) p = p.getParent();
    if (p == null) throw new IllegalStateException("database/migrations not found");
    return p;
  }

  @AfterAll void cleanup() {
    if (context != null) context.close();
    if (schemaCreated && schema.matches("ds_models_test_[0-9a-f]{32}")) root.execute("drop schema " + schema + " cascade");
  }

  @Configuration(proxyBeanMethods = false)
  @EnableTransactionManagement
  static class Transactions {
    @Bean PlatformTransactionManager transactionManager(JdbcTemplate jdbc) {
      return new DataSourceTransactionManager(jdbc.getDataSource());
    }
    @Bean ModelAdminController modelAdminController(JdbcTemplate jdbc) { return new ModelAdminController(jdbc, DEPLOYMENT_KEY, PREVIOUS_KEY); }
  }

  @Test void rolePermissionEditorMigrationGrantsDedicatedPermissionOnlyToSuperAdmin() {
    assertEquals(1, count("select count(*) from role_permissions rp join roles r on r.id=rp.role_id join permissions p on p.id=rp.permission_id where r.code='SUPER_ADMIN' and p.code='access.roles.write'"));
    assertEquals(0, count("select count(*) from role_permissions rp join roles r on r.id=rp.role_id join permissions p on p.id=rp.permission_id where r.code<>'SUPER_ADMIN' and p.code='access.roles.write'"));
  }

  @Test void credentialRotationReencryptsOldKeyRowsAndAuditsCount() {
    String code = nextCode();
    controller.configuration(code, configuration("Rotation", true, node("primary", "rotation-primary"), node("backup", "rotation-backup")));
    UUID credentialId = primaryCredential(code);
    String oldEnvelope = new CredentialCipher(PREVIOUS_KEY).encrypt("legacy-rotation-secret");
    jdbc.update("update provider_credentials set encrypted_secret=? where id=?", oldEnvelope, credentialId);
    long auditCountBefore = count("select count(*) from credential_rotation_audits");

    Map<String, Object> result = controller.reencryptCredentials("E-ROTATE");

    assertEquals(count("select count(*) from provider_credentials"), ((Number) result.get("updatedCount")).intValue());
    String rotated = jdbc.queryForObject("select encrypted_secret from provider_credentials where id=?", String.class, credentialId);
    assertNotEquals(oldEnvelope, rotated);
    assertEquals("legacy-rotation-secret", new CredentialCipher(DEPLOYMENT_KEY).decrypt(rotated));
    assertEquals(auditCountBefore + 1, count("select count(*) from credential_rotation_audits"));
    assertEquals("E-ROTATE", jdbc.queryForObject("select employee_no from credential_rotation_audits order by created_at desc limit 1", String.class));
    assertEquals(((Number) result.get("updatedCount")).intValue(), jdbc.queryForObject("select updated_count from credential_rotation_audits order by created_at desc limit 1", Integer.class));
  }

  @Test void oneUndecryptableCredentialLeavesWholeRotationUnmodified() {
    String code = nextCode();
    controller.configuration(code, configuration("Rotation rollback", true, node("primary", "rollback-primary"), node("backup", "rollback-backup")));
    UUID goodId = primaryCredential(code);
    UUID badId = jdbc.queryForObject("select id from provider_credentials where id<>? order by id limit 1", UUID.class, goodId);
    String goodBefore = jdbc.queryForObject("select encrypted_secret from provider_credentials where id=?", String.class, goodId);
    String badOriginal = jdbc.queryForObject("select encrypted_secret from provider_credentials where id=?", String.class, badId);
    String badBefore = "not-a-valid-envelope";
    jdbc.update("update provider_credentials set encrypted_secret=? where id=?", badBefore, badId);
    long auditCountBefore = count("select count(*) from credential_rotation_audits");

    ResponseStatusException failure = assertThrows(ResponseStatusException.class, () -> controller.reencryptCredentials("E-ROTATE"));

    assertEquals(409, failure.getStatusCode().value());
    assertEquals(goodBefore, jdbc.queryForObject("select encrypted_secret from provider_credentials where id=?", String.class, goodId));
    assertEquals(badBefore, jdbc.queryForObject("select encrypted_secret from provider_credentials where id=?", String.class, badId));
    assertEquals(auditCountBefore, count("select count(*) from credential_rotation_audits"));
    jdbc.update("update provider_credentials set encrypted_secret=? where id=?", badOriginal, badId);
  }

  @Test void credentialRotationPermissionMigrationIsExclusiveToSuperAdmin() {
    assertEquals(1, count("select count(*) from role_permissions rp join roles r on r.id=rp.role_id join permissions p on p.id=rp.permission_id where r.code='SUPER_ADMIN' and p.code='models.credentials.rotate'"));
    assertEquals(0, count("select count(*) from role_permissions rp join roles r on r.id=rp.role_id join permissions p on p.id=rp.permission_id where r.code<>'SUPER_ADMIN' and p.code='models.credentials.rotate'"));
  }

  @Test void createBothNodesAndListWithoutExposingCredentials() {
    String code = nextCode();
    controller.configuration(code, configuration("Display", true, node("primary", "primary-test-key"), node("backup", "backup-test-key")));
    assertEquals(2, count("select count(*) from model_endpoints e join models m on m.id=e.model_id where m.code=?", code));
    String envelope = jdbc.queryForObject("""
        select c.encrypted_secret from provider_credentials c join model_endpoints e on e.credential_id=c.id
        join models m on m.id=e.model_id where m.code=? and e.role='primary'
        """, String.class, code);
    assertEquals("primary-test-key", new CredentialCipher(DEPLOYMENT_KEY).decrypt(envelope));
    String listing = controller.list().toString();
    assertFalse(listing.contains("primary-test-key"));
    assertFalse(listing.contains("encrypted_secret"));
    assertFalse(listing.contains(envelope));
    assertTrue(listing.contains("credential_configured=true"));
  }

  @Test void editingWithBlankKeysRetainsCredentialsAndDisabledState() {
    String code = nextCode();
    controller.configuration(code, configuration("Before", false, node("primary", "key-a"), node("backup", "key-b")));
    UUID credentialBefore = primaryCredential(code);
    controller.configuration(code, configuration("After", false, node("primary", ""), node("backup", null)));
    assertEquals(credentialBefore, primaryCredential(code));
    assertEquals(0, count("select count(*) from model_endpoints e join models m on m.id=e.model_id where m.code=? and e.enabled", code));
    assertEquals("After", jdbc.queryForObject("select display_name from models where code=?", String.class, code));
  }

  @Test void backupFailureRollsBackModelPrimaryAndNewCredentialTogether() {
    String code = nextCode();
    controller.configuration(code, configuration("Before", true, node("primary", "old-primary"), node("backup", "old-backup")));
    UUID credentialBefore = primaryCredential(code);
    long credentialsBefore = count("select count(*) from provider_credentials");
    var changedBackup = new ModelAdminController.NodeRequest("backup", "openai_images", "https://changed.invalid/v1", "", 30000, 1);
    assertThrows(ResponseStatusException.class, () -> controller.configuration(code,
        configuration("Must rollback", false, node("primary", "new-primary"), changedBackup)));
    assertEquals("Before", jdbc.queryForObject("select display_name from models where code=?", String.class, code));
    assertEquals("active", jdbc.queryForObject("select status from models where code=?", String.class, code));
    assertEquals(credentialBefore, primaryCredential(code));
    assertEquals(credentialsBefore, count("select count(*) from provider_credentials"));
    assertEquals(2, count("select count(*) from model_endpoints e join models m on m.id=e.model_id where m.code=? and e.enabled", code));
  }

  @Test void legacyEndpointEditWithBlankKeyDoesNotEnableDisabledNode() {
    String code = nextCode();
    controller.configuration(code, configuration("Disabled", false, node("primary", "key-a"), node("backup", "key-b")));
    var request = new ModelAdminController.EndpointRequest(code, "primary", "Renamed", "openai_images",
        "https://primary.invalid/v1", "", 40000, 0);
    controller.endpoint(request);
    assertEquals(0, count("select count(*) from model_endpoints e join models m on m.id=e.model_id where m.code=? and e.enabled", code));
    assertEquals(40000, count("select e.timeout_ms from model_endpoints e join models m on m.id=e.model_id where m.code=? and e.role='primary'", code));
  }

  @Test void changingProviderViaLegacyApiDisablesOldCredentialEndpoints() {
    String code = nextCode();
    controller.configuration(code, configuration("Old provider", true, node("primary", "key-a"), node("backup", "key-b")));
    String newProvider = nextCode();
    controller.provider(new ModelAdminController.ProviderRequest(newProvider, "New", "xai_images"));
    controller.model(new ModelAdminController.ModelRequest(newProvider, code, "New provider", "test-image"));
    assertEquals(0, count("select count(*) from model_endpoints e join models m on m.id=e.model_id where m.code=? and e.enabled", code));
    assertThrows(ResponseStatusException.class, () -> controller.endpoint(new ModelAdminController.EndpointRequest(
        code, "primary", "primary", "openai_images", "https://primary.invalid/v1", "", 30000, 1)));
  }

  @Test void simultaneousSavesCannotMixPrimaryAndBackupFromDifferentForms() throws Exception {
    String code = nextCode();
    controller.configuration(code, configuration("Initial", true, node("primary", "initial-a"), node("backup", "initial-b")));
    var start = new CountDownLatch(1);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(() -> {
        assertTrue(start.await(5, TimeUnit.SECONDS));
        controller.configuration(code, configuration("First", true, node("primary", "first-a"), node("backup", "first-b")));
        return null;
      });
      var second = pool.submit(() -> {
        assertTrue(start.await(5, TimeUnit.SECONDS));
        controller.configuration(code, configuration("Second", false, node("primary", "second-a"), node("backup", "second-b")));
        return null;
      });
      start.countDown();
      first.get(15, TimeUnit.SECONDS);
      second.get(15, TimeUnit.SECONDS);
    }
    var rows = jdbc.queryForList("""
        select m.display_name,m.status,e.role,e.enabled,c.encrypted_secret
        from models m join model_endpoints e on e.model_id=m.id
        join provider_credentials c on c.id=e.credential_id where m.code=?
        """, code);
    assertEquals(2, rows.size());
    boolean firstWon = "First".equals(rows.getFirst().get("display_name"));
    for (var row : rows) {
      assertEquals(firstWon ? "First" : "Second", row.get("display_name"));
      assertEquals(firstWon ? "active" : "disabled", row.get("status"));
      assertEquals(firstWon, row.get("enabled"));
      String expectedKey = (firstWon ? "first-" : "second-") + ("primary".equals(row.get("role")) ? "a" : "b");
      assertEquals(expectedKey, new CredentialCipher(DEPLOYMENT_KEY).decrypt((String) row.get("encrypted_secret")));
    }
  }

  @Test void renamePreservesIdentityAndCredentialsAndRejectsDuplicate() {
    String oldCode = nextCode(), newCode = nextCode(), occupied = nextCode();
    controller.configuration(oldCode, configuration("Rename", false, node("primary", "a"), node("backup", "b")));
    UUID id = jdbc.queryForObject("select id from models where code=?", UUID.class, oldCode);
    UUID credential = primaryCredential(oldCode);
    var body = configuration("Renamed", false, node("primary", ""), node("backup", ""));
    controller.configuration(oldCode, new ModelAdminController.ConfigurationRequest(newCode, body.provider(), body.displayName(), body.providerModelId(), body.referenceImage(), body.enabled(), body.primary(), body.backup()));
    assertEquals(id, jdbc.queryForObject("select id from models where code=?", UUID.class, newCode));
    assertEquals(credential, primaryCredential(newCode));
    assertEquals(0, count("select count(*) from models where code=?", oldCode));
    controller.configuration(occupied, configuration("Other", false, node("primary", "a"), node("backup", "b")));
    assertThrows(ResponseStatusException.class, () -> controller.configuration(newCode, new ModelAdminController.ConfigurationRequest(occupied, body.provider(), body.displayName(), body.providerModelId(), false, false, body.primary(), body.backup())));
    assertEquals(id, jdbc.queryForObject("select id from models where code=?", UUID.class, newCode));
  }

  @Test void deleteDisabledConfigurationOnlyAndPreserveUnrelatedCredentials() {
    String code = nextCode();
    controller.configuration(code, configuration("Delete", true, node("primary", "a"), node("backup", "b")));
    UUID id = jdbc.queryForObject("select id from models where code=?", UUID.class, code);
    UUID credential = primaryCredential(code);
    assertThrows(ResponseStatusException.class, () -> controller.deleteModel(id));
    controller.toggleModel(id, new ModelAdminController.ToggleRequest(false));
    UUID orphan = jdbc.queryForObject("insert into provider_credentials(provider_id,encrypted_secret,fingerprint) select provider_id,?,? from models where id=? returning id", UUID.class,
        new CredentialCipher(DEPLOYMENT_KEY, PREVIOUS_KEY).encrypt("unrelated"), "unrelated", id);
    controller.deleteModel(id);
    assertEquals(0, count("select count(*) from models where id=?", id));
    assertEquals(0, count("select count(*) from model_endpoints where model_id=?", id));
    assertEquals(0, count("select count(*) from provider_credentials where id=?", credential));
    assertEquals(1, count("select count(*) from provider_credentials where id=?", orphan));
  }

  private ModelAdminController.ConfigurationRequest configuration(String display, boolean enabled,
      ModelAdminController.NodeRequest primary, ModelAdminController.NodeRequest backup) {
    return new ModelAdminController.ConfigurationRequest(new ModelAdminController.ProviderRequest("test_provider", "Test", "openai_images"),
        display, "test-image", false, enabled, primary, backup);
  }
  private ModelAdminController.NodeRequest node(String role, String key) {
    return new ModelAdminController.NodeRequest(role, "openai_images", "https://" + role + ".invalid/v1", key, 30000, 1);
  }
  private String nextCode() { return "TEST_" + UUID.randomUUID().toString().replace("-", ""); }
  private UUID primaryCredential(String code) {
    return jdbc.queryForObject("select e.credential_id from model_endpoints e join models m on m.id=e.model_id where m.code=? and e.role='primary'", UUID.class, code);
  }
  private long count(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }
}
