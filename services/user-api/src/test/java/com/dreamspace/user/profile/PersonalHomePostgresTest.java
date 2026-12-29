package com.dreamspace.user.profile;

import com.dreamspace.user.auth.UserAuthService;
import com.dreamspace.user.entitlement.CreditHistoryController;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** All rows and migrations live in a disposable schema, never in the local business schema. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
class PersonalHomePostgresTest {
  JdbcTemplate jdbc, root;
  TransactionTemplate tx;
  String schema;
  UUID owner, other;
  UserAuthService auth;
  PersonalHomeService home;

  @SuppressWarnings("unchecked")
  @BeforeEach void setup() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String name = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, name, password));
    schema = "ds_home_test_" + UUID.randomUUID().toString().replace("-", ""); root.execute("create schema " + schema);
    var ds = new DriverManagerDataSource(url + "?currentSchema=" + schema, name, password);
    jdbc = new JdbcTemplate(ds); tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    Path path = Path.of("").toAbsolutePath(); while (!Files.isDirectory(path.resolve("database/migrations"))) path = path.getParent();
    try (var paths = Files.list(path.resolve("database/migrations"))) {
      for (Path file : paths.filter(p -> p.toString().endsWith(".sql"))
          .sorted(java.util.Comparator.comparingInt(p -> Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())
        jdbc.execute(Files.readString(file).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
    }
    owner = user(); other = user(); home = new PersonalHomeService(jdbc);
    var redis = mock(StringRedisTemplate.class);
    HashOperations<String, Object, Object> hashes = mock(HashOperations.class); when(redis.opsForHash()).thenReturn(hashes);
    when(hashes.get(anyString(), eq("username"))).thenReturn("owner@test.invalid");
    when(hashes.get(anyString(), eq("userId"))).thenReturn(owner.toString());
    when(hashes.get(anyString(), eq("expiresAt"))).thenReturn(Instant.now().plusSeconds(600).toString());
    var updated = jdbc.queryForObject("select updated_at from users where id=?", java.sql.Timestamp.class, owner).toInstant();
    when(hashes.get(anyString(), eq("authUpdatedAt"))).thenReturn(updated.toString());
    auth = new UserAuthService("test", "unused-test-password", owner, 600, redis, jdbc, new com.dreamspace.user.entitlement.RewardService(jdbc));
  }
  @AfterEach void cleanup() { if (schema != null && schema.matches("ds_home_test_[0-9a-f]{32}")) root.execute("drop schema " + schema + " cascade"); }
  UUID user() {
    UUID id = UUID.randomUUID(); jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')", id, id + "@test.invalid");
    jdbc.update("insert into credit_accounts(user_id,available_points,frozen_points) values(?,100,7)", id); return id;
  }
  UUID task(UUID uid, boolean privateContent, boolean deleted) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,is_private,deleted_at) values(?,?,?,'owner prompt','9:16','2K',4,'succeeded',?,?)",
        id, uid, id.toString(), privateContent, deleted ? java.sql.Timestamp.from(Instant.now()) : null); return id;
  }
  UUID asset(UUID task, int index, String status, boolean deleted) {
    UUID id = UUID.randomUUID(); jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key,review_status,created_at,storage_deleted_at) values(?,?,?,?,?,'2026-11-25 10:00:00+08',?)",
        id, task, index, "isolated/" + id, status, deleted ? java.sql.Timestamp.from(Instant.now()) : null); return id;
  }

  @Test void galleryIncludesOwnPrivateAndPublicAssetsButNeverForeignDeletedOrUnapprovedImages() {
    UUID publicTask = task(owner, false, false), privateTask = task(owner, true, false);
    UUID published = asset(publicTask, 0, "approved", false), privateAsset = asset(privateTask, 0, "approved", false);
    asset(publicTask, 1, "pending", false); asset(publicTask, 2, "rejected", false); asset(publicTask, 3, "approved", true);
    asset(task(other, false, false), 0, "approved", false); asset(task(owner, false, true), 0, "approved", false);
    jdbc.update("insert into inspiration_items(asset_id,title,public_prompt,category,publish_status) values(?,'public title','public prompt','摄影','published')", published);
    var page = home.creations(owner, new GalleryQuery(null, 24, null, null));
    assertFalse(page.timeFiltered());
    assertEquals(2, page.total()); assertEquals(2, page.items().size());
    assertEquals(java.util.Set.of(published, privateAsset), new HashSet<>(page.items().stream().map(PersonalHomeService.Creation::assetId).toList()));
    assertTrue(page.items().stream().filter(i -> i.assetId().equals(published)).findFirst().orElseThrow().published());
    assertTrue(page.items().stream().filter(i -> i.assetId().equals(privateAsset)).findFirst().orElseThrow().privateContent());
    assertEquals("owner prompt", page.items().getFirst().prompt()); assertEquals("2K", page.items().getFirst().resolution());
    assertFalse(page.items().getFirst().imageUrl().contains("isolated/"));
  }

  @Test void keysetPagingIsStableForIdenticalTimesAndUnaffectedByNewImagesAtTheTop() {
    UUID task = task(owner, false, false); for (int i = 0; i < 35; i++) asset(task, i, "approved", false);
    var first = home.creations(owner, new GalleryQuery(null, 24, null, null)); assertEquals(24, first.items().size()); assertNotNull(first.nextCursor());
    UUID newest = asset(task(owner, false, false), 0, "approved", false);
    jdbc.update("update generation_assets set created_at=now() where id=?", newest);
    var second = home.creations(owner, new GalleryQuery(first.nextCursor(), 24, null, null)); assertEquals(11, second.items().size()); assertNull(second.nextCursor());
    var ids = new HashSet<>(first.items().stream().map(PersonalHomeService.Creation::assetId).toList());
    assertTrue(second.items().stream().noneMatch(i -> ids.contains(i.assetId()))); assertFalse(second.items().stream().anyMatch(i -> i.assetId().equals(newest)));
    assertEquals(newest, home.creations(owner, new GalleryQuery(null, 24, null, null)).items().getFirst().assetId());
  }

  @Test void filteredTotalsIncludeAllMatchingImagesBeforeTheCursorAndExcludeTheEnd() {
    UUID task = task(owner, true, false);
    for (int i = 0; i < 26; i++) asset(task, i, "approved", false);
    UUID before = asset(task, 26, "approved", false), end = asset(task, 27, "approved", false);
    jdbc.update("update generation_assets set created_at='2026-11-25T01:59:59.999999Z' where id=?", before);
    jdbc.update("update generation_assets set created_at='2026-11-25T03:00:00Z' where id=?", end);
    asset(task(other, false, false), 0, "approved", false);
    var from = Instant.parse("2026-11-25T02:00:00Z");
    var to = Instant.parse("2026-11-25T03:00:00Z");
    var first = home.creations(owner, new GalleryQuery(null, 24, from, to));
    assertTrue(first.timeFiltered());
    assertEquals(26, first.total());
    assertEquals(24, first.items().size());
    assertNotNull(first.nextCursor());
    var second = home.creations(owner, new GalleryQuery(first.nextCursor(), 24, from, to));
    assertTrue(second.timeFiltered());
    assertEquals(26, second.total());
    assertEquals(2, second.items().size());
    assertNull(second.nextCursor());
    for (var page : List.of(first, second)) assertTrue(page.items().stream().allMatch(i -> i.createdAt().equals(from)));
    assertEquals(1, home.creations(owner, new GalleryQuery(null, 24, null, from)).total());
    assertEquals(1, home.creations(owner, new GalleryQuery(null, 24, to, null)).total());
    assertEquals(0, home.creations(owner, new GalleryQuery(null, 24, to.plusSeconds(1), null)).total());
  }

  @Test void malformedCursorsAndPageSizesFailClosed() {
    assertThrows(ResponseStatusException.class, () -> home.creations(owner, new GalleryQuery("%%%", 24, null, null)));
    assertThrows(ResponseStatusException.class, () -> home.creations(owner, new GalleryQuery("a".repeat(181), 24, null, null)));
    assertThrows(ResponseStatusException.class, () -> home.creations(owner, new GalleryQuery(null, 0, null, null)));
    assertThrows(ResponseStatusException.class, () -> home.creations(owner, new GalleryQuery(null, 49, null, null)));
    assertTrue(home.creations(other, new GalleryQuery(null, 24, null, null)).items().isEmpty());
  }

  @Test void identityChangesAreOwnedIdempotentAuditedAndDoNotInvalidateSessionsOrChangeBalances() {
    var before = auth.profile("test"); assertFalse(before.nickname().contains("@"));
    var saved = tx.execute(s -> auth.updateIdentity("test", "  山野创作者  ", "  记录山川与光影  "));
    assertEquals("山野创作者", saved.nickname()); assertEquals("记录山川与光影", saved.biography());
    assertEquals(owner, auth.require("test").userId()); assertEquals(100, saved.availablePoints()); assertEquals(7, saved.frozenPoints());
    tx.execute(s -> auth.updateIdentity("test", "山野创作者", "记录山川与光影"));
    assertEquals(1, jdbc.queryForObject("select count(*) from user_profile_audits", Integer.class));
    assertNull(jdbc.queryForObject("select nickname from users where id=?", String.class, other));
    assertEquals(0, jdbc.queryForObject("select count(*) from credit_transactions", Integer.class));
  }

  @Test void invalidIdentityNeverPartiallyWritesOrChangesAuthentication() {
    for (String name : List.of("单", "名".repeat(25), "换\n行"))
      assertThrows(UserAuthService.InvalidIdentityException.class, () -> tx.execute(s -> auth.updateIdentity("test", name, "")));
    assertThrows(UserAuthService.InvalidIdentityException.class, () -> tx.execute(s -> auth.updateIdentity("test", "有效昵称", "介".repeat(121))));
    assertNull(jdbc.queryForObject("select nickname from users where id=?", String.class, owner));
    assertEquals(0, jdbc.queryForObject("select count(*) from user_profile_audits", Integer.class)); assertEquals(owner, auth.require("test").userId());
  }

  @Test void localizedCreditNotesPreserveOriginalAndOnlyClassifyReliableMetadata() {
    jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key,note) values(?,'recharge',5,'payment:test-order','在线充值 · paypal')", owner);
    jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key,note) values(?,'adjustment',3,'manual:test','管理员自由备注')", owner);
    var controller = new CreditHistoryController(auth,jdbc); var request = new MockHttpServletRequest();request.addHeader("Authorization","Bearer test");
    for(var row:controller.historyPage(request,null,30,null,null).getBody().items()) {
      if("recharge".equals(row.get("type"))) { assertEquals("billing.onlineTopup",row.get("note_key"));assertEquals("在线充值 · paypal",row.get("note")); }
      else {assertNull(row.get("note_key"));assertEquals("管理员自由备注",row.get("note"));}
    }
    assertEquals(2,jdbc.queryForObject("select count(*) from credit_transactions",Integer.class));
  }

  @Test void creditHistoryPagingRetainsOwnerBoundaryAndAllExistingLedgerRows() {
    for (int i = 0; i < 34; i++) jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key,created_at) values(?,'recharge',1,?,'2026-11-25 09:00:00+08')", owner, "home-ledger-" + i);
    jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key) values(?,'recharge',999,'foreign-ledger')", other);
    var controller = new CreditHistoryController(auth, jdbc); var request = new MockHttpServletRequest(); request.addHeader("Authorization", "Bearer test");
    var first = controller.historyPage(request, null, 30, null, null).getBody(); var second = controller.historyPage(request, first.nextCursor(), 30, null, null).getBody();
    assertEquals(30, first.items().size()); assertEquals(4, second.items().size()); assertNull(second.nextCursor());
    var ids = new HashSet<>(first.items().stream().map(i -> i.get("id")).toList());
    assertTrue(second.items().stream().noneMatch(i -> ids.contains(i.get("id"))));
    assertTrue(controller.history(request).stream().noneMatch(i -> ((Number)i.get("points")).longValue() == 999));
    assertEquals(35, jdbc.queryForObject("select count(*) from credit_transactions", Integer.class));
    assertThrows(ResponseStatusException.class, () -> controller.historyPage(request, "bad", 30, null, null));
  }

  @Test void creditHistoryTimeFilterUsesInclusiveStartExclusiveEndAndReturnsGenerationSize() {
    UUID taskId = UUID.randomUUID();
    jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key,created_at) values(?,'recharge',1,'before-range','2026-11-25 09:59:59+08')", owner);
    jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key,created_at) values(?,'recharge',1,'at-start','2026-11-25 10:00:00+08')", owner);
    jdbc.update("insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,reserved_points,charged_points,created_at) values(?,?,?,'portrait prompt','9:16','4K',2,'succeeded',14,14,'2026-11-25 11:00:00+08')", taskId, owner, "history-task");
    jdbc.update("insert into credit_transactions(user_id,task_id,type,points,idempotency_key,created_at) values(?,?,'charge',14,'task-charge','2026-11-25 11:00:00+08')", owner, taskId);
    jdbc.update("insert into credit_transactions(user_id,type,points,idempotency_key,created_at) values(?,'recharge',1,'at-end','2026-11-25 12:00:00+08')", owner);
    var controller = new CreditHistoryController(auth, jdbc); var request = new MockHttpServletRequest(); request.addHeader("Authorization", "Bearer test");
    Instant from = Instant.parse("2026-11-25T02:00:00Z"), to = Instant.parse("2026-11-25T04:00:00Z");
    var page = controller.historyPage(request, null, 30, from, to).getBody();
    assertEquals(2, page.items().size()); assertNull(page.nextCursor());
    assertEquals("9:16", page.items().getFirst().get("aspect_ratio"));
    assertEquals("4K", page.items().getFirst().get("resolution"));
    assertEquals("billing.taskCharge", page.items().getFirst().get("note_key"));
    assertEquals(2, page.items().getFirst().get("image_count"));
    assertThrows(ResponseStatusException.class, () -> controller.historyPage(request, null, 30, to, from));
  }
}
