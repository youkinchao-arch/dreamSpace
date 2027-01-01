package com.dreamspace.admin.generation;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.credits.GenerationReviewPolicy;
import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.credits.GenerationReconciliationService.Outcome;
import com.dreamspace.shared.credits.GenerationReconciliationService.Blocked;
import static org.mockito.Mockito.*;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL, isolated schema owned by this test. No Docker; no application business rows touched. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GenerationSettlementPostgresTest {
  private JdbcTemplate jdbc;
  private JdbcTemplate root;
  private String schema;
  private boolean schemaCreated;
  private GenerationReviewController review;
  private GenerationSettlementService settlement;

  @BeforeAll void database() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
    schema = "ds_settlement_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    schemaCreated = true;
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
    Path migrations = projectRoot().resolve("database/migrations");
    try (var paths = Files.list(migrations)) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".sql"))
          .sorted(java.util.Comparator.comparingInt(GenerationSettlementPostgresTest::migrationNumber).thenComparing(Path::toString)).toList()) {
        // Extensions are database-global, so do not create/drop one from a schema-isolated test.
        jdbc.execute(Files.readString(path).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
      }
    }
    review = new GenerationReviewController(jdbc);
    settlement = new GenerationSettlementService(jdbc);
  }

  private static int migrationNumber(Path path) {
    String name = path.getFileName().toString();
    return Integer.parseInt(name.substring(1, name.indexOf("__")));
  }

  private static Path projectRoot() {
    Path p = Path.of(System.getProperty("ds.projectRoot", System.getProperty("user.dir"))).toAbsolutePath();
    while (p != null && !Files.isDirectory(p.resolve("database/migrations"))) p = p.getParent();
    if (p == null) throw new IllegalStateException("database/migrations not found");
    return p;
  }

  @AfterAll void cleanup() {
    if (schemaCreated && root != null && schema != null && schema.matches("ds_settlement_test_[0-9a-f]{32}")) {
      root.execute("drop schema " + schema + " cascade");
    }
  }

  @Test void allApprovedAndDuplicateReviewChargeOnce() {
    Fixture f = fixture(3, 3);
    f.assets().forEach(a -> approve(a, true));
    f.assets().forEach(a -> approve(a, true));
    settlement.settleReviewed(f.task());
    balance(f, 7, 0, 3, "succeeded");
    assertEquals(1, number("select count(*) from credit_transactions where task_id=? and type='charge'", f.task()));
    grants(f, 1, 2);
  }

  @Test void previewReadsPendingWithoutSettlementAndDownloadStillRequiresApproval() throws Exception {
    Fixture f = fixture(2, 2);
    UUID asset = f.assets().getFirst();
    String key = "test/" + asset;
    ObjectStorage storage = org.mockito.Mockito.mock(ObjectStorage.class);
    org.mockito.Mockito.when(storage.exists(key)).thenReturn(true);
    org.mockito.Mockito.when(storage.get(key)).thenAnswer(ignored -> new ByteArrayInputStream(new byte[]{1, 2, 3}));
    var controller = new GenerationReviewController(jdbc, storage);
    try (var stream = controller.preview(asset).getBody().getInputStream()) {
      assertArrayEquals(new byte[]{1, 2, 3}, stream.readAllBytes());
    }
    balance(f, 8, 2, 0, "reviewing");
    assertEquals("pending", jdbc.queryForObject("select review_status from generation_assets where id=?", String.class, asset));
    assertEquals(404, assertThrows(ResponseStatusException.class, () -> controller.download(asset)).getStatusCode().value());
    approve(asset, true);
    try (var stream = controller.download(asset).getBody().getInputStream()) {
      assertArrayEquals(new byte[]{1, 2, 3}, stream.readAllBytes());
    }
    UUID rejected = f.assets().get(1);
    approve(rejected, false);
    assertEquals(404, assertThrows(ResponseStatusException.class, () -> controller.preview(rejected)).getStatusCode().value());
    balance(f, 9, 0, 1, "partially_succeeded");
  }

  @Test void partialSuccessChargesOnlyApprovedAndReleasesTheRestFifo() {
    Fixture f = fixture(4, 3); // one requested image was not produced
    approve(f.assets().get(0), true);
    approve(f.assets().get(1), false);
    balance(f, 6, 4, 0, "reviewing");
    approve(f.assets().get(2), true);
    balance(f, 8, 0, 2, "partially_succeeded");
    grants(f, 1, 1);
    assertEquals(2, number("select points from credit_transactions where task_id=? and type='release'", f.task()));
    assertEquals(2, number("""
        select sum(ca.points) from credit_allocations ca join credit_transactions ct on ct.id=ca.transaction_id
        where ct.task_id=? and ct.type='charge'
        """, f.task()));
    assertEquals(2, number("""
        select sum(ca.points) from credit_allocations ca join credit_transactions ct on ct.id=ca.transaction_id
        where ct.task_id=? and ct.type='release'
        """, f.task()));
  }

  @Test void rejectedResultsReleaseOnceAndCannotBeOverwritten() {
    Fixture f = fixture(2, 2);
    f.assets().forEach(a -> approve(a, false));
    f.assets().forEach(a -> approve(a, false));
    balance(f, 10, 0, 0, "rejected");
    grants(f, 0, 0);
    var error = assertThrows(ResponseStatusException.class, () -> approve(f.assets().getFirst(), true));
    assertEquals(409, error.getStatusCode().value());
    balance(f, 10, 0, 0, "rejected");
  }

  @Test void providerFailureReleasesOnce() {
    Fixture f = fixture(3, 0);
    settlement.fail(f.task());
    settlement.fail(f.task());
    balance(f, 10, 0, 0, "failed");
    grants(f, 0, 0);
  }

  @Test void runningTaskCannotClearClaimBeforeFailureSettlement() {
    Fixture f = fixture(3, 0);
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
        jdbc.update("update generation_tasks set claim_token=null,claimed_at=null where id=?", f.task()));
    balance(f, 7, 3, 0, "running");
    settlement.fail(f.task());
    jdbc.update("update generation_tasks set claim_token=null,claimed_at=null where id=? and status='failed'", f.task());
    balance(f, 10, 0, 0, "failed");
    assertNull(jdbc.queryForObject("select claim_token from generation_tasks where id=?", UUID.class, f.task()));
  }

  @Test void concurrentReviewOfDifferentAssetsAndDuplicateRequests() {
    Fixture f = fixture(4, 4);
    assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
      try (var pool = Executors.newFixedThreadPool(8)) {
        CountDownLatch start = new CountDownLatch(1);
        var futures = java.util.stream.IntStream.range(0, 8).mapToObj(i -> pool.submit((Callable<Void>) () -> {
          start.await(); approve(f.assets().get(i % 4), i % 4 < 2); return null;
        })).toList();
        start.countDown();
        for (var future : futures) future.get(10, TimeUnit.SECONDS);
      }
    });
    balance(f, 8, 0, 2, "partially_succeeded");
    grants(f, 1, 1);
    assertEquals(2, number("select count(*) from credit_transactions where task_id=? and type in ('charge','release')", f.task()));
  }

  @Test void inconsistentGrantRollsBackReviewAccountAndLedgerTogether() {
    Fixture f = fixture(3, 3);
    approve(f.assets().get(0), true);
    approve(f.assets().get(1), true);
    jdbc.update("update credit_grants set consumed_points=granted_points where id=?", f.grants().getLast());
    assertThrows(IllegalStateException.class, () -> approve(f.assets().get(2), true));
    balance(f, 7, 3, 0, "reviewing");
    assertEquals("pending", jdbc.queryForObject("select review_status from generation_assets where id=?", String.class, f.assets().get(2)));
    assertEquals(0, number("select consumed_points from credit_grants where id=?", f.grants().getFirst()));
    assertEquals(0, number("select count(*) from credit_transactions where task_id=? and type='charge'", f.task()));
  }

  @Test void otherUsersBalanceIsUnaffected() {
    Fixture f = fixture(2, 2);
    Fixture other = fixture(2, 2);
    f.assets().forEach(a -> approve(a, true));
    balance(other, 8, 2, 0, "reviewing");
    grants(other, 0, 0);
  }

  @Test void missingDecisionAndMissingAssetHaveExplicitErrors() {
    assertEquals(400, assertThrows(ResponseStatusException.class,
        () -> review.review(UUID.randomUUID(), new GenerationReviewController.ReviewRequest(null))).getStatusCode().value());
    assertEquals(404, assertThrows(ResponseStatusException.class,
        () -> approve(UUID.randomUUID(), true)).getStatusCode().value());
  }

  @Test void privateTasksCannotPublishOrRepublishAndDeletedReviewRemainsReachable() {
    Fixture f=fixture(2,2);f.assets().forEach(a->approve(a,true));
    jdbc.update("update generation_tasks set is_private=true where id=?",f.task());
    assertEquals(409,assertThrows(ResponseStatusException.class,()->review.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(0))).getStatusCode().value());
    jdbc.update("update generation_tasks set is_private=false where id=?",f.task());
    @SuppressWarnings("unchecked") var inspiration=(java.util.Map<String,Object>)review.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(0));
    UUID inspirationId=(UUID)inspiration.get("id");
    review.updateInspiration(inspirationId,new GenerationReviewController.InspirationStatusRequest("off_shelf"));
    jdbc.update("update generation_tasks set is_private=true where id=?",f.task());
    assertEquals(409,assertThrows(ResponseStatusException.class,()->review.updateInspiration(inspirationId,new GenerationReviewController.InspirationStatusRequest("published"))).getStatusCode().value());
    jdbc.update("update generation_tasks set is_private=false,deleted_at=now() where id=?",f.task());
    assertEquals(409,assertThrows(ResponseStatusException.class,()->review.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(1))).getStatusCode().value());
    Fixture pending=fixture(2,2);
    jdbc.update("update generation_tasks set deleted_at=now(),storage_cleanup_requested_at=now() where id=?",pending.task());
    assertNotNull(review.task(pending.task()));
    @SuppressWarnings("unchecked") var queue=(List<java.util.Map<String,Object>>)review.tasks("reviewing",null,null,null);
    assertTrue(queue.stream().anyMatch(t->t.get("id").equals(pending.task())));
    pending.assets().forEach(a->approve(a,true));
    balance(pending,8,0,2,"succeeded");
    assertNotNull(review.task(pending.task())); // accounting/audit metadata remains available after image cleanup
  }

  @Test void privacyAndPublicationSerializeOnParentTask() throws Exception {
    Fixture f=fixture(2,2);f.assets().forEach(a->approve(a,true));
    var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()));
    try(var executor=Executors.newSingleThreadExecutor()) {
      var started=new CountDownLatch(1);
      var pending=new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<Integer>>();
      tx.executeWithoutResult(ignored->{
        jdbc.queryForList("select id from generation_tasks where id=? for update",f.task());
        pending.set(executor.submit(()->{
          started.countDown();
          try { review.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(0));return 200; }
          catch(ResponseStatusException e) { return e.getStatusCode().value(); }
        }));
        try { assertTrue(started.await(5,TimeUnit.SECONDS)); } catch(InterruptedException e) { throw new RuntimeException(e); }
        jdbc.update("update generation_tasks set is_private=true where id=?",f.task());
      });
      assertEquals(409,pending.get().get(5,TimeUnit.SECONDS));
      assertEquals(0,number("select count(*) from inspiration_items where asset_id=?",f.assets().getFirst()));
    }
  }

  @Test void deletingInspirationOnlyDeletesFileWhenUserTaskIsDeleted(@org.junit.jupiter.api.io.TempDir Path directory) {
    var storage=new com.dreamspace.shared.storage.LocalObjectStorage(new com.dreamspace.shared.storage.StorageProperties("local",directory.toString(),"test",""));
    var lifecycle=new com.dreamspace.shared.storage.GenerationAssetLifecycle(jdbc,storage);
    var controller=new GenerationReviewController(jdbc,storage,lifecycle);
    Fixture f=fixture(2,2);f.assets().forEach(a->approve(a,true));
    for(UUID asset:f.assets()) storage.put("test/"+asset,new ByteArrayInputStream(new byte[]{1}),1,"image/png");
    @SuppressWarnings("unchecked") var a=(java.util.Map<String,Object>)controller.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(0));
    controller.deleteInspiration((UUID)a.get("id"));
    assertTrue(storage.exists("test/"+f.assets().getFirst()));
    @SuppressWarnings("unchecked") var b=(java.util.Map<String,Object>)controller.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(1));
    jdbc.update("update generation_tasks set deleted_at=now() where id=?",f.task());
    controller.deleteInspiration((UUID)b.get("id"));controller.deleteInspiration((UUID)b.get("id"));
    assertFalse(storage.exists("test/"+f.assets().get(1)));
    assertFalse(storage.exists("test/"+f.assets().getFirst())); // previous explicit deletion becomes eligible after task removal
    balance(f,8,0,2,"succeeded");
  }

  @Test void batchInspirationStatusIsAtomicAndIdempotent() {
    Fixture f=fixture(2,2);f.assets().forEach(a->approve(a,true));
    UUID first=publishInspiration(f,0,"batch-a"), second=publishInspiration(f,1,"batch-b");
    var request=new GenerationReviewController.InspirationBatchStatusRequest(List.of(first,second),"off_shelf");
    Map<String,Object> changed=review.updateInspirationsStatus(request);
    assertEquals(2,changed.get("updatedCount"));
    assertEquals(0,changed.get("unchangedCount"));
    assertEquals(2,number("select count(*) from inspiration_items where id in (?,?) and publish_status='off_shelf'",first,second));

    Map<String,Object> repeated=review.updateInspirationsStatus(request);
    assertEquals(0,repeated.get("updatedCount"));
    assertEquals(2,repeated.get("unchangedCount"));
  }

  @Test @SuppressWarnings("unchecked")
  void taskAndPublicationReadTheSameSpecsWithoutChangingSettlement() {
    Fixture f=fixture(2,2);
    f.assets().forEach(asset->approve(asset,true));
    assertNull(((Map<?,?>) review.task(f.task())).get("quality"));
    jdbc.update("""
        update generation_tasks set image_parameters='{"quality":"high","outputFormat":"jpeg"}',
          reference_object_key='private-only' where id=?
        """,f.task());
    jdbc.update("update generation_assets set pixel_width=1672,pixel_height=941,content_type='image/jpeg',byte_size=1024 where task_id=?",f.task());
    var row=(Map<?,?>)review.task(f.task());
    assertEquals("high",row.get("quality"));
    assertEquals(true,row.get("has_reference_image"));
    assertFalse(row.toString().contains("private-only"));
    var tasks=(List<Map<String,Object>>)review.tasks("all",null,null,null);
    assertEquals("jpeg",tasks.stream().filter(task->f.task().equals(task.get("id"))).findFirst().orElseThrow().get("output_format"));
    assertEquals(1024L,((List<Map<String,Object>>)review.assets(f.task())).getFirst().get("byte_size"));
    publishInspiration(f,0,"test");
    review.publishInspirationsFromTasks(new GenerationReviewController.InspirationBatchTaskRequest(List.of(f.task())));
    var items=((List<Map<String,Object>>)review.inspirations("published")).stream()
        .filter(item->f.assets().contains(item.get("asset_id"))).toList();
    assertEquals(2,items.size());
    for (var item:items) {
      assertEquals(2,item.get("image_count"));
      assertEquals("high",item.get("quality"));
      assertEquals("jpeg",item.get("output_format"));
      assertEquals(1672,item.get("pixel_width"));
    }
    var users=new com.dreamspace.admin.users.UserAdminController(jdbc);
    for (boolean allowed : List.of(false,true)) {
      var rows=(List<Map<String,Object>>)users.tasks(allowed,f.user(),1,20).get("items");
      assertEquals(allowed, rows.getFirst().containsKey("quality"));
      var details=new com.dreamspace.admin.operations.OperationsAdminController(jdbc)
          .reconciliationDetails(allowed, null, null, f.task().toString());
      assertEquals(allowed, ((List<Map<String,Object>>)details.get("tasks")).getFirst().containsKey("output_format"));
    }
    assertEquals(1,number("select count(*) from credit_transactions where task_id=? and type='charge'",f.task()));
  }

  @Test @SuppressWarnings("unchecked")
  void inspirationManagementResolvesLateAnalysisWithoutWritingOverPublicationSnapshots() {
    Fixture f=fixture(2,2);
    f.assets().forEach(asset->approve(asset,true));
    publishInspiration(f,0,"test");
    var one = f.assets().getFirst();
    var two = f.assets().getLast();
    java.util.function.Function<UUID,String> title = asset -> (String)
        ((List<Map<String,Object>>)review.inspirations("published")).stream()
        .filter(row->asset.equals(row.get("asset_id"))).findFirst().orElseThrow().get("title");
    assertEquals("",title.apply(one));
    jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version,status,attempts,tags,title)
        values(?,1,'succeeded',1,array['春日','桥畔','水彩'],'桥畔春日')
        """,f.task());
    review.publishInspirationsFromTasks(new GenerationReviewController.InspirationBatchTaskRequest(List.of(f.task())));
    assertEquals("桥畔春日",title.apply(one));
    assertEquals("桥畔春日",title.apply(two));
    assertEquals(2,number("select count(*) from inspiration_items where asset_id in (?,?) and title=''",one,two));
    jdbc.update("update inspiration_items set title='原有标题' where asset_id=?",one);
    jdbc.update("update inspiration_items set public_prompt='edited' where asset_id in (?,?)",one,two);
    assertEquals("原有标题",title.apply(one));
    assertEquals("",title.apply(two));
    assertEquals(1,number("select count(*) from credit_transactions where task_id=? and type='charge'",f.task()));
  }

  @Test void batchPublishCreatesOnlyEligibleInspirationsAndSkipsPrivateAndRepeatedAssets() {
    Fixture visible=fixture(2,2);visible.assets().forEach(asset->approve(asset,true));
    Fixture privateSource=fixture(2,2);privateSource.assets().forEach(asset->approve(asset,true));
    long chargesBefore=number("select count(*) from credit_transactions where task_id in (?,?) and type='charge'",visible.task(),privateSource.task());
    jdbc.update("update generation_tasks set is_private=true where id=?",privateSource.task());
    UUID eligible=visible.assets().getFirst(),privateAsset=privateSource.assets().getFirst(),missing=UUID.randomUUID();
    @SuppressWarnings("unchecked") Map<String,Object> first=(Map<String,Object>)review.publishInspirations(new GenerationReviewController.InspirationBatchPublishRequest(List.of(eligible,privateAsset,missing)));
    assertEquals(3,first.get("requestedCount"));assertEquals(1,first.get("publishedCount"));assertEquals(2,first.get("skippedCount"));
    assertEquals(1,number("select count(*) from inspiration_items where asset_id=?",eligible));
    assertEquals(0,number("select count(*) from inspiration_items where asset_id=?",privateAsset));
    assertEquals("",jdbc.queryForObject("select title from inspiration_items where asset_id=?",String.class,eligible));
    assertEquals("推荐",jdbc.queryForObject("select category from inspiration_items where asset_id=?",String.class,eligible));
    assertEquals("test-only",jdbc.queryForObject("select public_prompt from inspiration_items where asset_id=?",String.class,eligible));
    @SuppressWarnings("unchecked") Map<String,Object> repeated=(Map<String,Object>)review.publishInspirations(new GenerationReviewController.InspirationBatchPublishRequest(List.of(eligible)));
    assertEquals(0,repeated.get("publishedCount"));assertEquals(1,repeated.get("skippedCount"));
    assertEquals(chargesBefore,number("select count(*) from credit_transactions where task_id in (?,?) and type='charge'",visible.task(),privateSource.task()));
  }

  @Test void taskBatchPublishExpandsEligibleAssetsAndSkipsPrivateTasks() {
    Fixture visible=fixture(2,2); visible.assets().forEach(asset -> approve(asset,true));
    Fixture privateSource=fixture(2,2); privateSource.assets().forEach(asset -> approve(asset,true));
    jdbc.update("update generation_tasks set is_private=true where id=?", privateSource.task());
    @SuppressWarnings("unchecked") Map<String,Object> result=(Map<String,Object>)review.publishInspirationsFromTasks(
        new GenerationReviewController.InspirationBatchTaskRequest(List.of(visible.task(), privateSource.task())));
    assertEquals(2,result.get("requestedTaskCount"));
    assertEquals(2,result.get("publishedCount"));
    assertEquals(1,result.get("skippedCount"));
    assertEquals(2,number("select count(*) from inspiration_items where asset_id in (?,?)",visible.assets().getFirst(),visible.assets().get(1)));
    assertEquals(0,number("select count(*) from inspiration_items where asset_id in (?,?)",privateSource.assets().getFirst(),privateSource.assets().get(1)));
  }

  @Test void batchInspirationFailureDoesNotPartiallyChangeRows() {
    Fixture visible=fixture(2,2);approve(visible.assets().getFirst(),true);
    UUID visibleId=publishInspiration(visible,0,"visible");
    Fixture privateSource=fixture(2,2);approve(privateSource.assets().getFirst(),true);
    jdbc.update("update generation_tasks set is_private=true where id=?",privateSource.task());
    UUID privateAsset=privateSource.assets().getFirst();
    UUID privateId=UUID.randomUUID();
    jdbc.update("""
        insert into inspiration_items(id,asset_id,title,public_prompt,category,authorization_status,review_status,publish_status)
        values(?,?,?,'test prompt','摄影','internal','approved','off_shelf')
        """,privateId,privateAsset,"private-source");

    var privateFailure=assertThrows(ResponseStatusException.class,()->review.updateInspirationsStatus(
        new GenerationReviewController.InspirationBatchStatusRequest(List.of(visibleId,privateId),"published")));
    assertEquals(409,privateFailure.getStatusCode().value());
    assertEquals("published",jdbc.queryForObject("select publish_status from inspiration_items where id=?",String.class,visibleId));
    assertEquals("off_shelf",jdbc.queryForObject("select publish_status from inspiration_items where id=?",String.class,privateId));

    var missingFailure=assertThrows(ResponseStatusException.class,()->review.updateInspirationsStatus(
        new GenerationReviewController.InspirationBatchStatusRequest(List.of(visibleId,UUID.randomUUID()),"off_shelf")));
    assertEquals(404,missingFailure.getStatusCode().value());
    assertEquals("published",jdbc.queryForObject("select publish_status from inspiration_items where id=?",String.class,visibleId));
  }

  private void approve(UUID asset, boolean result) {
    review.review(asset, new GenerationReviewController.ReviewRequest(result));
  }

  @SuppressWarnings("unchecked") private UUID publishInspiration(Fixture f,int index,String title) {
    var created=(Map<String,Object>)review.publishInspiration(f.task(),new GenerationReviewController.InspirationRequest(index));
    return (UUID)created.get("id");
  }

  private Fixture pending(int count, boolean scheduled) {
    Fixture f = fixture(count, 0);
    jdbc.update("update generation_tasks set status='reconciliation_required',claim_token=null where id=?",f.task());
    if (scheduled) GenerationReconciliationService.schedule(jdbc, f.task(), false);
    return f;
  }

  private void due(Fixture f) {
    jdbc.update("update generation_reconciliations set deadline_at=now()-interval '1 minute',next_check_at=now() where task_id=?",f.task());
  }

  @Test void unregisteredHistoryRequiresExplicitAuthorizedDecisionAndAuditsOnlyOnce() {
    Fixture f = pending(3, false);
    var storage = mock(ObjectStorage.class);
    var reconcile = new GenerationReconciliationService(jdbc, storage);
    assertEquals(Outcome.ALREADY_HANDLED, reconcile.automatic(f.task()));
    assertFalse(reconcile.claim(100).contains(f.task()));
    var api = new GenerationReviewController(jdbc,storage);
    var request = new GenerationReviewController.ReleaseRequest(f.user(),3,"Confirmed no delivery");
    assertEquals(403,assertThrows(ResponseStatusException.class,()->api.release(f.task(),request,false,"test")).getStatusCode().value());
    assertEquals(400,assertThrows(ResponseStatusException.class,()->api.release(f.task(),
        new GenerationReviewController.ReleaseRequest(f.user(),3,"  "),true,"test")).getStatusCode().value());
    assertEquals(409,assertThrows(ResponseStatusException.class,()->api.release(f.task(),
        new GenerationReviewController.ReleaseRequest(f.user(),2,"stale"),true,"test")).getStatusCode().value());
    assertEquals(409,assertThrows(ResponseStatusException.class,()->api.release(f.task(),
        new GenerationReviewController.ReleaseRequest(UUID.randomUUID(),3,"other"),true,"test")).getStatusCode().value());
    verifyNoInteractions(storage);
    balance(f,7,3,0,"reconciliation_required");
    api.release(f.task(),request,true,"operator-1");
    assertEquals(409,assertThrows(ResponseStatusException.class,()->api.release(f.task(),request,true,"operator-2")).getStatusCode().value());
    balance(f,10,0,0,"failed");
    assertEquals(1,number("select count(*) from credit_transactions where task_id=? and type='release' and points=3",f.task()));
    assertEquals(1,number("select count(*) from generation_reconciliations where task_id=? and resolution='manual' and released_points=3 and operator_no='operator-1' and reason='Confirmed no delivery'",f.task()));
    var detail=(Map<?,?>)api.task(f.task());
    assertEquals("manual", detail.get("reconciliation_resolution"));
    assertEquals(3, ((Number)detail.get("released_points")).intValue());
    assertEquals(2, number("select count(*) from credit_allocations a join credit_transactions c on c.id=a.transaction_id where c.task_id=? and c.type='release'",f.task()));
    grants(f,0,0);
  }

  @Test void newUncertainTaskWaitsThenReleasesEvenIfSessionWasHidden() {
    Fixture f = pending(3,true);
    var reconcile = new GenerationReconciliationService(jdbc, mock(ObjectStorage.class));
    assertEquals(1, number("select count(*) from generation_reconciliations where task_id=? and deadline_at-started_at=interval '15 minutes'",f.task()));
    assertTrue(reconcile.claim(100).contains(f.task()));
    assertFalse(reconcile.claim(100).contains(f.task()));
    assertThrows(Blocked.class, () -> reconcile.manual(f.task(),new GenerationReconciliationService.Decision(f.user(),3,"test","too early")));
    assertEquals(Outcome.WAITING,reconcile.automatic(f.task()));
    balance(f,7,3,0,"reconciliation_required");
    jdbc.update("update generation_tasks set deleted_at=now() where id=?",f.task());
    due(f);
    assertTrue(reconcile.claim(100).contains(f.task()));
    assertEquals(Outcome.RELEASED,reconcile.automatic(f.task()));
    assertEquals(Outcome.ALREADY_HANDLED,reconcile.automatic(f.task()));
    balance(f,10,0,0,"failed");
    assertEquals(1,number("select count(*) from generation_reconciliations where task_id=? and resolution='timeout' and released_points=3",f.task()));
    assertEquals(1,number("select count(*) from generation_tasks where id=? and deleted_at is not null", f.task()));
  }

  @Test void htmlIsDueImmediatelyAndConcurrentWorkersAndOperatorOnlyReleaseOnce() throws Exception {
    Fixture f = pending(4,false);
    GenerationReconciliationService.schedule(jdbc,f.task(),true);
    var storage = mock(ObjectStorage.class);
    var service = new GenerationReconciliationService(jdbc,storage);
    assertTrue(service.claim(100).contains(f.task()));
    try (var pool=Executors.newFixedThreadPool(8)) {
      var gate = new CountDownLatch(1);
      var decision = new GenerationReconciliationService.Decision(f.user(),4,"operator","no image");
      var futures=java.util.stream.IntStream.range(0,8).mapToObj(i->pool.submit((Callable<Outcome>)()->{
        gate.await();
        return i%2==0 ? service.automatic(f.task()) : service.manual(f.task(),decision);
      })).toList();
      gate.countDown();
      int releases=0;
      for(var future:futures) if(future.get(10,TimeUnit.SECONDS)==Outcome.RELEASED) releases++;
      assertEquals(1,releases);
    }
    balance(f,10,0,0,"failed");
    assertEquals(1,number("select count(*) from credit_transactions where task_id=? and type='release'",f.task()));
    assertEquals(1,number("select count(*) from generation_reconciliations where task_id=? and resolution in ('manual','invalid_html')",f.task()));
    when(storage.exists(anyString())).thenReturn(true);
    assertEquals(Outcome.ALREADY_HANDLED,service.automatic(f.task()));
    assertEquals(0,number("select count(*) from generation_assets where task_id=?",f.task()));
  }

  @Test void unreadableStorageAndChangedLedgerNeverBecomeNoResult() {
    Fixture f=pending(3,true);
    due(f);
    ObjectStorage store=mock(ObjectStorage.class);
    var service=new GenerationReconciliationService(jdbc,store);
    when(store.exists(anyString())).thenThrow(new IllegalStateException("offline"));
    assertEquals("storage",assertThrows(Blocked.class,()->service.automatic(f.task())).kind());
    balance(f,7,3,0,"reconciliation_required");
    reset(store);
    jdbc.update("update credit_transactions set points=4 where task_id=?",f.task());
    assertEquals("ledger",assertThrows(Blocked.class,()->service.automatic(f.task())).kind());
    balance(f,7,3,0,"reconciliation_required");
    assertEquals(0,number("select count(*) from credit_transactions where task_id=? and type='release'",f.task()));
    assertEquals(1,number("select count(*) from generation_reconciliations where task_id=? and issue='ledger' and resolved_at is null",f.task()));
    jdbc.update("update credit_transactions set points=3 where task_id=?",f.task());
    assertEquals(Outcome.RELEASED,service.automatic(f.task()));
    balance(f,10,0,0,"failed");
  }

  @Test void partialRecoveryKeepsApprovalAndOnlyChargesReviewedImages() {
    Fixture f=pending(3,true);
    ObjectStorage store=mock(ObjectStorage.class);
    String key="generation/"+f.task()+"/1.png";
    when(store.exists(key)).thenReturn(true);
    byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=");
    when(store.get(key)).thenAnswer(i->new ByteArrayInputStream(png));
    var service=new GenerationReconciliationService(jdbc,store);
    assertEquals(Outcome.WAITING,service.automatic(f.task()));
    due(f);
    assertEquals("assets",assertThrows(Blocked.class,()->service.manual(f.task(),
        new GenerationReconciliationService.Decision(f.user(),3,"operator","verify"))).kind());
    Boolean old=jdbc.queryForObject("select review_required from generation_review_policy where id=1",Boolean.class);
    jdbc.update("update generation_review_policy set review_required=true where id=1");
    try {
      assertEquals(Outcome.RECOVERED,service.automatic(f.task()));
      balance(f,7,3,0,"reviewing");
      UUID id=jdbc.queryForObject("select id from generation_assets where task_id=? and asset_index=1 and review_status='pending'",UUID.class,f.task());
      approve(id,true);
      balance(f,9,0,1,"partially_succeeded");
      assertEquals(2,number("select points from credit_transactions where task_id=? and type='release'",f.task()));
      grants(f,1,0);
    } finally { jdbc.update("update generation_review_policy set review_required=? where id=1",old); }
  }

  @Test void existingPendingRowNeedsAConfirmedMatchingObjectBeforeRecovery() {
    Fixture f = pending(2,true);
    due(f);
    var store = mock(ObjectStorage.class);
    var service = new GenerationReconciliationService(jdbc,store);
    String key="generation/"+f.task()+"/0.png";
    jdbc.update("insert into generation_assets(task_id,asset_index,object_key) values (?,0,?)",f.task(),key);
    assertEquals("assets",assertThrows(Blocked.class,()->service.automatic(f.task())).kind());
    when(store.exists(key)).thenReturn(true);
    when(store.get(key)).thenAnswer(i->new ByteArrayInputStream(new byte[]{1,2,3}));
    assertEquals("assets",assertThrows(Blocked.class,()->service.automatic(f.task())).kind());
    byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=");
    when(store.get(key)).thenAnswer(i->new ByteArrayInputStream(png));
    jdbc.update("update generation_assets set pixel_width=2 where task_id=?",f.task());
    assertEquals("assets",assertThrows(Blocked.class,()->service.automatic(f.task())).kind());
    balance(f,8,2,0,"reconciliation_required");
    jdbc.update("update generation_assets set pixel_width=null where task_id=?",f.task());
    Boolean old=jdbc.queryForObject("select review_required from generation_review_policy where id=1",Boolean.class);
    jdbc.update("update generation_review_policy set review_required=true where id=1");
    try {
      assertEquals(Outcome.RECOVERED,service.automatic(f.task()));
      assertEquals(1, number("select count(*) from generation_assets where task_id=? and pixel_width=1",f.task()));
      balance(f,8,2,0,"reviewing");
      approve(jdbc.queryForObject("select id from generation_assets where task_id=?",UUID.class,f.task()),false);
      balance(f,10,0,0,"rejected");
      assertEquals(2,number("select points from credit_transactions where task_id=? and type='release'",f.task()));
      assertEquals(Outcome.ALREADY_HANDLED,service.automatic(f.task()));
    } finally { jdbc.update("update generation_review_policy set review_required=? where id=1",old); }
  }

  @Test void transactionFailureRestoresFreezeAndNextWorkerCanResumeExpiredLease() {
    Fixture f = pending(3,true);
    due(f);
    var service = new GenerationReconciliationService(jdbc,mock(ObjectStorage.class));
    assertTrue(service.claim(100).contains(f.task()));
    // Simulate a crash after claiming. A fresh worker may resume the row when the lease expires.
    var replacement = new GenerationReconciliationService(jdbc,mock(ObjectStorage.class));
    assertFalse(replacement.claim(100).contains(f.task()));
    jdbc.update("update generation_reconciliations set next_check_at=now() where task_id=?",f.task());
    assertTrue(replacement.claim(100).contains(f.task()));
    jdbc.execute("alter table generation_reconciliations add constraint test_interrupted_"+f.task().toString().replace("-","")
        +" check (task_id<>'"+f.task()+"' or resolution is null)");
    try {
      assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->replacement.automatic(f.task()));
      balance(f,7,3,0,"reconciliation_required");
      assertEquals(0,number("select count(*) from credit_transactions where task_id=? and type='release'",f.task()));
      assertEquals(0,number("select count(*) from generation_reconciliations where task_id=? and resolved_at is not null",f.task()));
    } finally {
      jdbc.execute("alter table generation_reconciliations drop constraint test_interrupted_"+f.task().toString().replace("-",""));
    }
    assertEquals(Outcome.RELEASED,replacement.automatic(f.task()));
    balance(f,10,0,0,"failed");
  }

  @Test void incorrectBatchAllocationBlocksSettlementEvenWhenTotalsMatch() {
    Fixture f=pending(3,true);
    due(f);
    jdbc.update("update credit_allocations set points=case when grant_id=? then 2 else 1 end where transaction_id in "
        +"(select id from credit_transactions where task_id=?)",f.grants().getFirst(),f.task());
    var service=new GenerationReconciliationService(jdbc,mock(ObjectStorage.class));
    assertEquals("ledger",assertThrows(Blocked.class,()->service.automatic(f.task())).kind());
    balance(f,7,3,0,"reconciliation_required");
    assertEquals(0,number("select count(*) from credit_transactions where task_id=? and type='release'",f.task()));
  }

  @Test void storedVideoUsesSharedSwitchAndDoesNotRevisitAlreadyPendingClips() {
    var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    var policy = new GenerationReviewPolicy(jdbc, settlement);
    tx.executeWithoutResult(status -> {
      status.setRollbackOnly(); // The switch and both orders are local to this test.
      jdbc.update("update generation_review_policy set review_required=true where id=1");
      Fixture manual = storedVideo();
      policy.applyStoredVideo(manual.task());
      jdbc.update("update generation_review_policy set review_required=false where id=1");
      Fixture automatic = storedVideo();
      policy.applyStoredVideo(automatic.task());
      settlement.settleReviewed(automatic.task());
      balance(manual, 7, 3, 0, "reviewing");
      videoState(manual, "reviewing", "pending", 0);
      balance(automatic, 7, 0, 3, "succeeded");
      videoState(automatic, "approved", "approved", 1);
      grants(automatic, 1, 2);
    });
  }

  @Test void failedVideoChargeRollsBackApprovalAuditAndFifoTogether() {
    var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    Fixture f = tx.execute(status -> storedVideo());
    var policy = new GenerationReviewPolicy(jdbc, settlement);
    assertThrows(IllegalStateException.class, () -> policy.applyStoredVideo(f.task()));
    assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
      jdbc.update("update generation_review_policy set review_required=false where id=1");
      jdbc.update("update credit_grants set consumed_points=granted_points where id=?", f.grants().getLast());
      policy.applyStoredVideo(f.task());
    }));
    balance(f, 7, 3, 0, "reviewing");
    videoState(f, "reviewing", "pending", 0);
    grants(f, 0, 0);
  }

  private void videoState(Fixture f, String stage, String reviewStatus, int charges) {
    assertEquals(stage, jdbc.queryForObject("select stage from video_jobs where task_id=?", String.class, f.task()));
    assertEquals(reviewStatus, jdbc.queryForObject("select review_status from generation_assets where task_id=?", String.class, f.task()));
    assertEquals(charges, number("select count(*) from video_job_events where task_id=? and action='auto_approve'", f.task()));
    assertEquals(charges, number("select count(*) from credit_transactions where task_id=? and type='charge'", f.task()));
    assertEquals(0, number("select count(*) from credit_transactions where task_id=? and type='release'", f.task()));
  }

  /** One private clip backed by the same three-point FIFO reservation as the image tests. */
  private Fixture storedVideo() {
    Fixture f = fixture(3, 0);
    UUID draft = UUID.randomUUID(), pub = UUID.randomUUID(), node = UUID.randomUUID();
    jdbc.update("insert into model_drafts(id,preset_code,preset_version,version) values(?,'V12',1,1)", draft);
    jdbc.update("""
        insert into model_draft_versions(draft_id,version,configuration,dimensions,price_count,missing_count,
            missing_config,changed_by,changes,request_id,request_digest)
        values(?,1,'{}','{}',1,0,'{}','test','{}',gen_random_uuid(),repeat('a',64))
        """, draft);
    jdbc.update("insert into video_publications(id,draft_id,current_version,enabled) values(?,?,1,true)", pub, draft);
    jdbc.update("""
        insert into video_publication_versions(publication_id,version,draft_id,draft_version,protocol,published_by)
        values(?,1,?,1,'bailian_video','test')
        """, pub, draft);
    jdbc.update("""
        insert into video_publication_nodes(id,publication_id,version,role,base_url,timeout_ms,encrypted_secret)
        values(?,?,1,'primary','https://video.invalid',5000,'test-only')
        """, node, pub);
    jdbc.update("""
        update generation_tasks set status='reviewing',claim_token=null,media_type='video',is_private=true,
          image_count=null,image_cost_points=null,aspect_ratio='16:9',resolution='720p',clip_count=1,duration_seconds=5,
          reference_count=0,request_fingerprint=repeat('f',64),video_publication_id=?,video_publication_version=1,
          video_quote_id=gen_random_uuid(),video_model_name='test',
          video_parameters='{"mode":"text","unit":"clip","points":3,"total":3,"spec":"720p","promotion":false,"durationSeconds":5}'
        where id=?
        """, pub, f.task());
    String video = "test/" + f.task() + ".mp4", cover = "test/" + f.task() + ".jpg";
    jdbc.update("""
        insert into video_jobs(task_id,publication_id,version,node_id,stage,attempt,next_run_at,
            channel_digest,upstream_id,accepted_at,receipt)
        values(?,?,1,?,'reviewing',1,null,repeat('a',64),?,now(),jsonb_build_object('videoKey',?::text,'coverKey',?::text))
        """, f.task(), pub, node, f.task().toString(), video, cover);
    jdbc.update("""
        insert into generation_assets(task_id,asset_index,media_type,object_key,cover_key,byte_size,cover_size,
            content_type,pixel_width,pixel_height,duration_ms,video_codec)
        values(?,0,'video',?,?,1024,128,'video/mp4',1280,720,5000,'h264')
        """, f.task(), video, cover);
    return f;
  }

  private Fixture fixture(int requested, int actual) {
    UUID user = UUID.randomUUID(), task = UUID.randomUUID(), reserve = UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,?)", user, user + "@test.invalid", "test-only");
    jdbc.update("insert into credit_accounts(user_id,available_points,frozen_points) values(?,?,?)", user, 10-requested, requested);
    jdbc.update("""
        insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,reserved_points,claim_token)
        values(?,?,?,'test-only','1:1','2K',?,?,?,?)
        """, task, user, task.toString(), requested, actual == 0 ? "running" : "reviewing", requested,
        actual == 0 ? UUID.randomUUID() : null);
    jdbc.update("insert into credit_transactions(id,user_id,task_id,type,points,idempotency_key) values(?,?,?,'reserve',?,?)",
        reserve, user, task, requested, "task:" + task + ":reserve");
    UUID plan = jdbc.queryForObject("select v.id from plan_versions v join plans p on p.id=v.plan_id where p.code='PLAN_10'", UUID.class);
    var grants = new java.util.ArrayList<UUID>();
    for (int i = 0; i < 2; i++) {
      UUID sub = UUID.randomUUID(), grant = UUID.randomUUID();
      int points = i == 0 ? 1 : 9;
      jdbc.update("""
          insert into subscriptions(id,user_id,plan_version_id,plan_code_snapshot,price_cents,granted_points)
          values(?,?,?,'PLAN_10',1000,?)
          """, sub, user, plan, points);
      jdbc.update("insert into credit_grants(id,subscription_id,user_id,granted_points,created_at) values(?,?,?,?,?::timestamptz)",
          grant, sub, user, points, "2026-01-0" + (i + 1) + " 00:00:00+08");
      jdbc.update("insert into credit_allocations(transaction_id,grant_id,points) values(?,?,?)", reserve, grant, i == 0 ? 1 : requested - 1);
      grants.add(grant);
    }
    var assets = new java.util.ArrayList<UUID>();
    for (int i = 0; i < actual; i++) {
      UUID asset = UUID.randomUUID();
      jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key) values(?,?,?,?)", asset, task, i, "test/" + asset);
      assets.add(asset);
    }
    return new Fixture(user, task, assets, grants);
  }

  private long number(String sql, Object... args) { return jdbc.queryForObject(sql, Long.class, args); }
  private void balance(Fixture f, long available, long frozen, long charged, String status) {
    assertEquals(available, number("select available_points from credit_accounts where user_id=?", f.user()));
    assertEquals(frozen, number("select frozen_points from credit_accounts where user_id=?", f.user()));
    assertEquals(charged, number("select charged_points from generation_tasks where id=?", f.task()));
    assertEquals(status, jdbc.queryForObject("select status from generation_tasks where id=?", String.class, f.task()));
  }
  private void grants(Fixture f, long first, long second) {
    for (int i = 0; i < 2; i++) {
      long expected = i == 0 ? first : second;
      assertEquals(expected, number("select consumed_points from credit_grants where id=?", f.grants().get(i)));
      assertEquals(expected, number("select s.used_points from subscriptions s join credit_grants g on g.subscription_id=s.id where g.id=?", f.grants().get(i)));
    }
  }
  private record Fixture(UUID user, UUID task, List<UUID> assets, List<UUID> grants) {}

  @Test void manualRetryIsRevisionFencedRedactedAndDoesNotTouchTheLedger() throws Exception {
    Fixture f=pending(2,true);
    var task=f.task();
    var writer=java.util.Set.of("generation.write");
    var json=new com.fasterxml.jackson.databind.ObjectMapper();
    var body=json.createObjectNode().put("revision",0);
    assertEquals(false,((Map<?,?>)review.task(task)).get("can_retry_download"));
    assertEquals(409,assertThrows(ResponseStatusException.class,
        ()->review.retryDownload(task,body,writer,"E1")).getStatusCode().value());
    jdbc.update("""
        insert into task_attempts(task_id,attempt_no,node_role,provider_code,provider_model_id,request_snapshot,
          response_status,upstream_image_count,lifecycle_state) values(?,1,'primary','test','test','{}',200,2,'response_received')
        """,task);
    jdbc.update("""
        insert into generation_image_receipts(task_id,attempt_no,encrypted_result,state,failure_code)
        values(?,1,'v1:private-encrypted-receipt-never-projected','waiting','timeout')
        """,task);
    var detail=(Map<?,?>)review.task(task);
    assertEquals(true,detail.get("can_retry_download"));
    assertEquals("waiting",detail.get("download_state"));
    assertFalse(detail.toString().contains("private-encrypted"));
    assertFalse(review.tasks("reconciliation_required","","","").toString().contains("private-encrypted"));
    assertEquals(403,assertThrows(ResponseStatusException.class,
        ()->review.retryDownload(task,body,java.util.Set.of("generation.read"),"E1")).getStatusCode().value());
    assertEquals(400,assertThrows(ResponseStatusException.class,
        ()->review.retryDownload(task,body.deepCopy().put("url","https://example.invalid"),writer,"E1")).getStatusCode().value());
    var start=new CountDownLatch(1);
    Callable<Integer> retry=()->{
      start.await(5,TimeUnit.SECONDS);
      try {
        assertEquals(Map.of("taskId",task,"revision",1,"status","queued"),review.retryDownload(task,body,writer,"E1"));
        return 200;
      } catch (ResponseStatusException e) {return e.getStatusCode().value();}
    };
    try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
      var a=pool.submit(retry);
      var b=pool.submit(retry);
      start.countDown();
      assertEquals(java.util.Set.of(200,409),java.util.Set.of(a.get(8,TimeUnit.SECONDS),b.get(8,TimeUnit.SECONDS)));
    }
    assertEquals(false,((Map<?,?>)review.task(task)).get("can_retry_download"));
    assertEquals(1,number("""
        select count(*) from generation_image_receipts where task_id=? and requested_by='E1'
          and manual_tries=1 and state='queued' and revision=1 and auto_tries=0
        """,task));
    jdbc.update("update generation_image_receipts set state='waiting',revision=2 where task_id=?",task);
    assertEquals(409,assertThrows(ResponseStatusException.class,
        ()->review.retryDownload(task,body,writer,"E1")).getStatusCode().value());
    review.retryDownload(task,body.put("revision",2),writer,"E1");
    jdbc.update("update generation_image_receipts set state='waiting',revision=4 where task_id=?",task);
    assertEquals(409,assertThrows(ResponseStatusException.class,
        ()->review.retryDownload(task,body.put("revision",4),writer,"E1")).getStatusCode().value());
    jdbc.update("update generation_image_receipts set manual_tries=1 where task_id=?",task);
    due(f);
    assertEquals(409,assertThrows(ResponseStatusException.class,
        ()->review.retryDownload(task,body,writer,"E1")).getStatusCode().value());
    assertEquals(1,number("select count(*) from task_attempts where task_id=?",task));
    balance(f,8,2,0,"reconciliation_required");
  }
}
