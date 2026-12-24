package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Isolated PostgreSQL schema; no worker, real provider calls, or business data changes. */
@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class GenerationSessionsPostgresTest {
  JdbcTemplate jdbc, root;
  String schema;
  TransactionTemplate tx;
  GenerationTaskService tasks;
  GenerationSessionService sessions;
  UUID user;
  @BeforeEach void setup() throws Exception {
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String username=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing");
    String password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,username,password));
    schema="ds_sessions_test_"+UUID.randomUUID().toString().replace("-","");
    root.execute("create schema "+schema);
    var ds=new DriverManagerDataSource(url+"?currentSchema="+schema,username,password);
    jdbc=new JdbcTemplate(ds); tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    Path path=Path.of("").toAbsolutePath();
    while(!Files.isDirectory(path.resolve("database/migrations"))) path=path.getParent();
    try(var paths=Files.list(path.resolve("database/migrations"))) {
      for(Path file:paths.filter(p->p.toString().endsWith(".sql")).sorted(java.util.Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())
        jdbc.execute(Files.readString(file).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    tasks=new GenerationTaskService(jdbc,new ObjectMapper()); sessions=new GenerationSessionService(jdbc);
    user=UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')",user,user+"@test.invalid");
    jdbc.update("insert into credit_accounts(user_id,available_points) values(?,100)",user);
    UUID plan=jdbc.queryForObject("select id from plan_versions limit 1",UUID.class), sub=UUID.randomUUID();
    jdbc.update("insert into subscriptions(id,user_id,plan_version_id,plan_code_snapshot,price_cents,granted_points) values(?,?,?,'TEST',1000,100)",sub,user,plan);
    jdbc.update("insert into credit_grants(subscription_id,user_id,granted_points) values(?,?,100)",sub,user);
  }
  @AfterEach void cleanup() { if(schema!=null && schema.matches("ds_sessions_test_[0-9a-f]{32}")) root.execute("drop schema "+schema+" cascade"); }
  GenerationTaskService.TaskView create(UUID session,String key) {
    return tx.execute(s->tasks.create(user,key,new GenerationTaskService.CreateTask("画面比例 9:16，测试风景","16:9","4K",3,null,session)));
  }
  @Test void repeatSubmissionRetryAndRestoreKeepOneConversationAndReserveFullCount() {
    UUID session=UUID.randomUUID(); var first=create(session,"first"); var second=create(session,"second");
    assertEquals(session,first.sessionId()); assertEquals(session,second.sessionId());
    assertEquals("9:16",second.aspectRatio()); assertEquals(3,second.imageCount());
    assertEquals(second.id(),create(session,"second").id());
    assertEquals(94,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
    assertEquals(2,tasks.list(user).size());
    for(int i=0;i<3;i++) assertEquals(1,tx.execute(s->sessions.restore(user,List.of())).size());
    var mixed = new GenerationTaskService.CreateTask("比例9:16，比例16:9","1:1","2K",1,null,session);
    var third = tx.execute(s -> tasks.create(user, "conflict", mixed));
    assertEquals("1:1", third.aspectRatio());
    assertEquals("2048x2048", third.imageParameters().size());
    assertEquals(mixed.prompt(), third.prompt());
    assertEquals(third.id(), tx.execute(s -> tasks.create(user, "conflict", mixed)).id());
    assertEquals(93,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
  }
  @Test void oldCacheEvidenceIsUsedOnceWithoutMergingUncertainTasks() {
    var a=create(UUID.randomUUID(),"a"); var b=create(UUID.randomUUID(),"b"); var unknown=create(UUID.randomUUID(),"u");
    jdbc.update("update generation_tasks set session_id=null where user_id=?",user);
    jdbc.update("delete from generation_sessions where user_id=?",user);
    var evidence=List.of(new GenerationSessionService.LegacySession("原会话",List.of(a.id(),b.id())));
    var restored=tx.execute(s->sessions.restore(user,evidence)); assertEquals(2,restored.size());
    assertEquals(tasks.require(user,a.id()).sessionId(),tasks.require(user,b.id()).sessionId());
    assertNotEquals(tasks.require(user,a.id()).sessionId(),tasks.require(user,unknown.id()).sessionId());
    assertEquals(restored,tx.execute(s->sessions.restore(user,evidence)));
  }
  @Test void taskDeletePreservesConversationOtherTasksAndAccountingAndForeignAccessFails() {
    UUID session=UUID.randomUUID(); var a=create(session,"a"); var b=create(session,"b");
    tx.executeWithoutResult(s->tasks.recycle(user,a.id()));
    assertEquals(List.of(b.id()),tasks.list(user).stream().map(GenerationTaskService.TaskView::id).toList());
    assertEquals(1,tx.execute(s->sessions.restore(user,List.of())).size());
    assertEquals(2,jdbc.queryForObject("select count(*) from generation_tasks where user_id=?",Integer.class,user));
    assertThrows(GenerationTaskService.TaskNotFoundException.class,()->tasks.require(UUID.randomUUID(),b.id()));
    UUID foreign=UUID.randomUUID(); jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')",foreign,foreign+"@test.invalid");
    UUID foreignSession=UUID.randomUUID(); jdbc.update("insert into generation_sessions(id,user_id) values(?,?)",foreignSession,foreign);
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->create(foreignSession,"foreign"));
    assertEquals(94,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
    tx.executeWithoutResult(s->sessions.delete(user,session));
    assertTrue(tasks.list(user).isEmpty()); assertTrue(tx.execute(s->sessions.restore(user,List.of())).isEmpty());
    assertThrows(GenerationTaskService.InvalidTaskException.class,()->create(session,"deleted"));
  }
  @Test void conversationOrderIsStableAndBasedOnTaskCreationNotStatusUpdates() {
    UUID a=UUID.randomUUID(),b=UUID.randomUUID(); var first=create(a,"a"); var second=create(b,"b");
    jdbc.update("update generation_tasks set created_at='2026-09-16 09:00:00+08',updated_at=now() where id=?",first.id());
    var rows=tx.execute(s->sessions.restore(user,List.of())); assertEquals(b,rows.getFirst().get("id"));
    for(int i=0;i<4;i++) assertEquals(rows,tx.execute(s->sessions.restore(user,List.of())));
    create(a,"a-new"); assertEquals(a,tx.execute(s->sessions.restore(user,List.of())).getFirst().get("id"));
  }
  @Test void ambiguousCacheEvidenceAndDeletedHistoryAreNeverMergedOrResurrected() {
    var a=create(UUID.randomUUID(),"a"); var b=create(UUID.randomUUID(),"b"); var removed=create(UUID.randomUUID(),"removed");
    tx.executeWithoutResult(s->tasks.recycle(user,removed.id()));
    jdbc.update("update generation_tasks set session_id=null where user_id=?",user);
    jdbc.update("delete from generation_sessions where user_id=?",user);
    var evidence=List.of(new GenerationSessionService.LegacySession("one",List.of(a.id(),b.id(),removed.id())),
        new GenerationSessionService.LegacySession("two",List.of(a.id())));
    var rows=tx.execute(s->sessions.restore(user,evidence));
    assertEquals(2,rows.size());
    assertNotEquals(tasks.require(user,a.id()).sessionId(),tasks.require(user,b.id()).sessionId());
    assertNull(jdbc.queryForObject("select session_id from generation_tasks where id=?",UUID.class,removed.id()));
    assertEquals(rows,tx.execute(s->sessions.restore(user,evidence)));
  }
  @Test void sameTimestampUsesStableIdTieBreaker() {
    UUID a=UUID.randomUUID(),b=UUID.randomUUID(); create(a,"a"); create(b,"b");
    jdbc.update("update generation_tasks set created_at='2026-09-17 10:00:00+08' where user_id=?",user);
    var expected=java.util.stream.Stream.of(a,b).sorted(java.util.Comparator.comparing(UUID::toString).reversed()).toList();
    for(int i=0;i<3;i++) assertEquals(expected,tx.execute(s->sessions.restore(user,List.of())).stream().map(row->row.get("id")).toList());
  }
  @Test void privacyIsOwnedIdempotentRemovesInspirationsAndDoesNotRepublish() {
    var task=create(UUID.randomUUID(),"privacy");
    UUID asset=UUID.randomUUID();
    jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key,review_status) values(?,?,0,?,'approved')",asset,task.id(),"test/"+asset);
    jdbc.update("insert into inspiration_items(asset_id,title,public_prompt,category,review_status,publish_status) values(?,'test','test prompt','摄影','approved','published')",asset);
    assertThrows(GenerationTaskService.TaskNotFoundException.class,()->tx.execute(t->tasks.privacy(UUID.randomUUID(),task.id(),true)));
    var feed=new com.dreamspace.user.operations.InspirationController(jdbc,org.mockito.Mockito.mock(com.dreamspace.shared.storage.ObjectStorage.class));
    assertEquals(1,feed.list().getBody().size());
    assertTrue(tx.execute(t->tasks.privacy(user,task.id(),true)).privateContent());
    assertTrue(feed.list().getBody().isEmpty());
    assertEquals(404,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->feed.image(asset)).getStatusCode().value());
    assertTrue(tx.execute(t->tasks.privacy(user,task.id(),true)).privateContent());
    assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_items where asset_id=?",Integer.class,asset));
    assertEquals(1,jdbc.queryForObject("select count(*) from generation_privacy_audits where task_id=?",Integer.class,task.id()));
    assertFalse(tx.execute(t->tasks.privacy(user,task.id(),false)).privateContent());
    assertEquals(0,jdbc.queryForObject("select count(*) from inspiration_items where asset_id=?",Integer.class,asset));
    assertEquals(97,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
  }

  @Test void retryInheritsPrivateSourceEvenWhenClientSendsFalseAndRejectsForeignSource() {
    var source=create(UUID.randomUUID(),"source");
    tx.execute(t->tasks.privacy(user,source.id(),true));
    var request=new GenerationTaskService.CreateTask("test","1:1","2K",1,null,source.sessionId(),null,false,source.id());
    assertTrue(tx.execute(t->tasks.create(user,"retry-private",request)).privateContent());
    assertThrows(GenerationTaskService.TaskNotFoundException.class,()->tx.execute(t->tasks.create(user,"bad-source",
      new GenerationTaskService.CreateTask("test","1:1","2K",1,null,source.sessionId(),null,false,UUID.randomUUID()))));
    assertEquals(96,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
  }

  @Test void immediateDeletionRetainsOnlyReferencedImageAndHistoricalFilesAreExcluded(@org.junit.jupiter.api.io.TempDir Path directory) {
    var storage=new com.dreamspace.shared.storage.LocalObjectStorage(new com.dreamspace.shared.storage.StorageProperties("local",directory.toString(),"test",""));
    var lifecycle=new com.dreamspace.shared.storage.GenerationAssetLifecycle(jdbc,storage);
    var service=new GenerationTaskService(jdbc,new ObjectMapper(),null,null,lifecycle);
    var task=create(UUID.randomUUID(),"delete-files");
    jdbc.update("update generation_tasks set status='succeeded' where id=?",task.id());
    UUID[] assets={UUID.randomUUID(),UUID.randomUUID()};
    for(int n=0;n<2;n++) {
      String key="generation/"+assets[n];
      storage.put(key,new java.io.ByteArrayInputStream(new byte[]{1}),1,"image/png");
      jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key,review_status) values(?,?,?,?,'approved')",assets[n],task.id(),n,key);
    }
    jdbc.update("insert into inspiration_items(asset_id,title,public_prompt,category,review_status,publish_status) values(?,'keep off shelf','test prompt','摄影','approved','off_shelf')",assets[0]);
    var auth=org.mockito.Mockito.mock(com.dreamspace.user.auth.UserAuthService.class);
    org.mockito.Mockito.when(auth.require("test")).thenReturn(new com.dreamspace.user.auth.UserAuthService.Session(user,"test",java.time.Instant.now().plusSeconds(60),0,0));
    var request=new org.springframework.mock.web.MockHttpServletRequest();request.addHeader("Authorization","Bearer test");
    var access=new GenerationAssetController(auth,jdbc,storage);
    assertNotNull(access.download(request,assets[0]));
    tx.executeWithoutResult(t->service.recycle(user,task.id()));
    assertEquals(404,assertThrows(org.springframework.web.server.ResponseStatusException.class,()->access.download(request,assets[0])).getStatusCode().value());
    assertTrue(storage.exists("generation/"+assets[0]));
    assertFalse(storage.exists("generation/"+assets[1]));
    tx.executeWithoutResult(t->service.recycle(user,task.id())); // idempotent
    assertEquals(1,jdbc.queryForObject("select cleanup_attempts from generation_assets where id=?",Integer.class,assets[1]));
    jdbc.update("delete from inspiration_items where asset_id=?",assets[0]);
    lifecycle.retry();
    assertFalse(storage.exists("generation/"+assets[0]));
    assertEquals(97,jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Integer.class,user));
    var old=create(UUID.randomUUID(),"historical");
    String oldKey="generation/old"; storage.put(oldKey,new java.io.ByteArrayInputStream(new byte[]{1}),1,"image/png");
    jdbc.update("insert into generation_assets(task_id,asset_index,object_key) values(?,0,?)",old.id(),oldKey);
    jdbc.update("update generation_tasks set deleted_at=now(),status='succeeded' where id=?",old.id());
    lifecycle.retry(); assertTrue(storage.exists(oldKey));
  }

  @Test void storageFailureIsDurableAndLateResultsWaitForSettlement() {
    var storage=org.mockito.Mockito.mock(com.dreamspace.shared.storage.ObjectStorage.class);
    var lifecycle=new com.dreamspace.shared.storage.GenerationAssetLifecycle(jdbc,storage);
    var service=new GenerationTaskService(jdbc,new ObjectMapper(),null,null,lifecycle);
    var task=create(UUID.randomUUID(),"late");
    tx.executeWithoutResult(t->service.recycle(user,task.id()));
    UUID asset=UUID.randomUUID();String key="generation/late";
    jdbc.update("insert into generation_assets(id,task_id,asset_index,object_key) values(?,?,0,?)",asset,task.id(),key);
    jdbc.update("update generation_tasks set status='reviewing' where id=?",task.id());
    lifecycle.retry(); org.mockito.Mockito.verifyNoInteractions(storage);
    org.mockito.Mockito.doThrow(new IllegalStateException("test storage failure")).doNothing().when(storage).delete(key);
    jdbc.update("update generation_tasks set status='succeeded' where id=?",task.id());
    lifecycle.retry();
    assertNull(jdbc.queryForObject("select storage_deleted_at from generation_assets where id=?",java.time.OffsetDateTime.class,asset));
    assertEquals(1,jdbc.queryForObject("select cleanup_attempts from generation_assets where id=?",Integer.class,asset));
    assertNotNull(jdbc.queryForObject("select cleanup_last_error from generation_assets where id=?",String.class,asset));
    jdbc.update("update generation_assets set cleanup_next_attempt_at=now() where id=?",asset);
    lifecycle.retry();
    assertNotNull(jdbc.queryForObject("select storage_deleted_at from generation_assets where id=?",java.time.OffsetDateTime.class,asset));
    org.mockito.Mockito.verify(storage,org.mockito.Mockito.times(2)).delete(key);
  }

  @Test void sessionDeletionCleansAllUnreferencedImages(@org.junit.jupiter.api.io.TempDir Path directory) {
    var storage=new com.dreamspace.shared.storage.LocalObjectStorage(new com.dreamspace.shared.storage.StorageProperties("local",directory.toString(),"test",""));
    var lifecycle=new com.dreamspace.shared.storage.GenerationAssetLifecycle(jdbc,storage);
    var service=new GenerationSessionService(jdbc,lifecycle);
    UUID session=UUID.randomUUID();
    var a=create(session,"s-a");var b=create(session,"s-b");
    for(var task:List.of(a,b)) {
      String key="generation/"+task.id();storage.put(key,new java.io.ByteArrayInputStream(new byte[]{1}),1,"image/png");
      jdbc.update("insert into generation_assets(task_id,asset_index,object_key) values(?,0,?)",task.id(),key);
      jdbc.update("update generation_tasks set status='succeeded' where id=?",task.id());
    }
    tx.executeWithoutResult(t->service.delete(user,session));
    assertFalse(storage.exists("generation/"+a.id()));assertFalse(storage.exists("generation/"+b.id()));
    tx.executeWithoutResult(t->service.delete(user,session));
  }

}
