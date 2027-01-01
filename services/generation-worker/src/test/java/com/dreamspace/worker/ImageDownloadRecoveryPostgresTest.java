package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.credits.GenerationReconciliationService.Outcome;
import com.dreamspace.shared.credits.GenerationReconciliationService.Blocked;
import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.queue.*;
import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.storage.ObjectStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.UnknownHostException;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real queue handler and ledger in a disposable schema. The two HTTP transports never leave the JVM. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ImageDownloadRecoveryPostgresTest {
  private JdbcTemplate jdbc;
  private JdbcTemplate root;
  private String schema;
  private boolean schemaCreated;
  private TransactionTemplate tx;
  private final ObjectMapper json=new ObjectMapper();
  private final CredentialCipher cipher=new CredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
  private final UUID publication=UUID.randomUUID();
  private final ObjectStorage storage=mock(ObjectStorage.class);
  private final Map<String,byte[]> files=new ConcurrentHashMap<>();
  private byte[] picture;
  private GenerationReconciliationService service;
  private static final String URL="https://cdn.example/res?signature=private-value";
  private GenerationSettlementService settlement;

  @BeforeAll void database() throws Exception {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String user = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
    schema = "ds_recovery_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    schemaCreated = true;
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, user, password));
    Path migrations = projectRoot().resolve("database/migrations");
    try (var paths = Files.list(migrations)) {
      for (Path path : paths.filter(p -> p.toString().endsWith(".sql"))
          .sorted(java.util.Comparator.comparingInt(ImageDownloadRecoveryPostgresTest::migrationNumber).thenComparing(Path::toString)).toList()) {
        // Extensions are database-global, so do not create/drop one from a schema-isolated test.
        jdbc.execute(Files.readString(path).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;", ""));
      }
    }
    tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    service=new GenerationReconciliationService(jdbc,storage);
    seed();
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
    if (schemaCreated && root != null && schema != null && schema.matches("ds_recovery_test_[0-9a-f]{32}")) {
      root.execute("drop schema " + schema + " cascade");
    }
  }


  private void seed() throws Exception {
    var out=new ByteArrayOutputStream();
    javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(30,30,1),"PNG",out);
    picture=out.toByteArray();
    when(storage.exists(anyString())).thenAnswer(c->files.containsKey(c.getArgument(0,String.class)));
    when(storage.get(anyString())).thenAnswer(c->new ByteArrayInputStream(files.get(c.getArgument(0,String.class))));
    doAnswer(c->{files.put(c.getArgument(0),c.getArgument(1,InputStream.class).readAllBytes()); return null;})
        .when(storage).put(anyString(),any(),anyLong(),anyString());
    jdbc.update("update generation_review_policy set review_required=true where id=1");
    tx.executeWithoutResult(ignored->{
      UUID draft=UUID.randomUUID(), key=UUID.randomUUID(), endpoint=UUID.randomUUID();
      jdbc.update("""
          insert into model_presets(code,version,media,source_name,definition,binding)
          values('Pfixture',1,'image','fixture','{"modes":["text"]}',
            '{"template":"I34","provider":"test","adapter":"relay_image_2k",
              "models":{"image":"无限制-Seedream-5.5-2K"},"choices":[{"id":"first"}]}')
          """);
      jdbc.update("insert into model_drafts(id,preset_code,preset_version,version) values(?,'Pfixture',1,1)",draft);
      jdbc.update("""
          insert into model_draft_versions(draft_id,version,configuration,dimensions,price_count,missing_count,
            missing_config,changed_by,changes,request_id,request_digest)
          values(?,1,'{"fields":{"ratio":["默认"],"resolution":["2K"],"count":["1","2","3","4"]},
            "modes":[{"id":"text"}]}','{}',1,0,'{}','test','{}',gen_random_uuid(),repeat('a',64))
          """,draft);
      jdbc.update("""
          insert into image_publications(id,model_id,draft_id,current_version)
          select ?,id,?,1 from models where code='IMAGE_DEFAULT'
          """,publication,draft);
      jdbc.update("""
          insert into image_publication_versions(publication_id,version,draft_id,draft_version,display_name,
            adapter,provider_code,provider_model_id,reference_image,published_by)
          values(?,1,?,1,'测试','relay_image_2k','OPENAI','无限制-Seedream-5.5-2K',false,'test')
          """,publication,draft);
      jdbc.update("""
          insert into provider_credentials(id,provider_id,encrypted_secret,fingerprint)
          select ?,provider_id,?,repeat('a',64) from models where code='IMAGE_DEFAULT'
          """,key,cipher.encrypt("test-credential"));
      jdbc.update("""
          insert into model_endpoints(id,model_id,credential_id,role,node_name,protocol,base_url)
          select ?,id,?,'primary','test','openai_images','https://provider.invalid' from models where code='IMAGE_DEFAULT'
          """,endpoint,key);
      jdbc.update("""
          insert into image_publication_nodes(publication_id,version,endpoint_id,role,protocol,base_url,
            credential_id,timeout_ms,max_retries)
          values(?,1,?,'primary','openai_images','https://provider.invalid',?,5000,0)
          """,publication,endpoint,key);
    });
  }

  private UUID task(int count,boolean sequential) {
    UUID user=UUID.randomUUID(),id=UUID.randomUUID(),reserve=UUID.randomUUID(),recharge=UUID.randomUUID(),grant=UUID.randomUUID();
    jdbc.update("insert into users(id,email,password_hash) values(?,?,'test')",user,user+"@test.invalid");
    jdbc.update("insert into credit_accounts(user_id,available_points,frozen_points) values(?,?,?)",user,10-count,count);
    jdbc.update("insert into credit_transactions(id,user_id,type,points,idempotency_key) values(?,?,'recharge',10,?)",
        recharge,user,"test:"+id);
    jdbc.update("""
        insert into credit_grants(id,user_id,granted_points,source,source_transaction_id)
        values(?,?,10,'admin_recharge',?)
        """,grant,user,recharge);
    if (sequential) {
      jdbc.update("""
          insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,
            reserved_points,image_publication_id,image_publication_version,image_model_name,per_image,reference_count,
            image_parameters,image_pricing_snapshot)
          values(?,?,?,'test-only','默认','2K',?,'queued',?,?,1,'测试',true,0,
            '{"size":"auto","selectedAspectRatio":"默认","ratioSource":"selection"}',
            jsonb_build_object('mode','text','source','independent','points',1,'total',?::integer,'spec','base',
                'count',?::integer,'promotion',false,'revision',1))
          """,id,user,id.toString(),count,count,publication,count,count);
      for (int i=0;i<count;i++) jdbc.update("insert into generation_image_units(task_id,unit_index) values(?,?)",id,i);
    } else {
      jdbc.update("""
          insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,status,
            reserved_points,claim_token) values(?,?,?,'test-only','1:1','2K',?,'running',?,gen_random_uuid())
          """,id,user,id.toString(),count,count);
    }
    jdbc.update("insert into credit_transactions(id,user_id,task_id,type,points,idempotency_key) values(?,?,?,'reserve',?,?)",
        reserve,user,id,count,"task:"+id+":reserve");
    jdbc.update("insert into credit_allocations(transaction_id,grant_id,points) values(?,?,?)",reserve,grant,count);
    return id;
  }

  private String status(UUID id) {
    return jdbc.queryForObject("select status from generation_tasks where id=?",String.class,id);
  }

  private Map<String,Object> receipt(UUID id) {
    return jdbc.queryForMap("select * from generation_image_receipts where task_id=?",id);
  }

  private long number(UUID id,String sql) { return jdbc.queryForObject(sql,Long.class,id); }

  private void ready(UUID id) {
    jdbc.update("update generation_image_receipts set retry_at=now() where task_id=?",id);
    jdbc.update("update generation_reconciliations set next_check_at=now() where task_id=?",id);
  }

  private void expire(UUID id) {
    jdbc.update("update generation_reconciliations set next_check_at=now(),deadline_at=now() where task_id=?",id);
  }

  private ImageDownloadRecovery worker(HttpImageProvider.Download get) {
    return new ImageDownloadRecovery(jdbc,storage,cipher,json,get);
  }

  private void dispatch(UUID id,boolean fail) {
    dispatch(id,fail,false,false);
  }

  @SuppressWarnings("unchecked")
  private void dispatch(UUID id,boolean fail,boolean reset,boolean afterHeaders) {
    var inbox=mock(DurableInbox.class);
    when(inbox.begin(anyString(),any())).thenReturn(true);
    var posts=new AtomicInteger();
    var gets=new AtomicInteger();
    var http=mock(HttpClient.class);
    when(http.sendAsync(any(HttpRequest.class),any(HttpResponse.BodyHandler.class))).thenAnswer(c->{
      posts.incrementAndGet();
      assertEquals("POST",c.getArgument(0,HttpRequest.class).method());
      if (reset && !afterHeaders)
        return CompletableFuture.failedFuture(new java.net.SocketException("Connection reset " + URL));
      HttpResponse<InputStream> reply=mock(HttpResponse.class);
      when(reply.statusCode()).thenReturn(200);
      when(reply.headers()).thenReturn(HttpHeaders.of(Map.of("x-request-id",List.of("rid-test")),(k,v)->true));
      when(reply.body()).thenReturn(reset ? new InputStream() {
        @Override public int read() throws IOException { throw new java.net.SocketException("Connection reset "+URL); }
      } : new ByteArrayInputStream(("{\"data\":[{\"url\":\""+URL+"\"}]}").getBytes()));
      return CompletableFuture.completedFuture(reply);
    });
    var provider=new HttpImageProvider(json,http,http,(uri,timeout)->{
      var saved=receipt(id);
      if ("received".equals(saved.get("state")) && !saved.toString().contains("private-value")
          && URL.equals(uri.toString())) gets.incrementAndGet();
      if (fail) throw new UnknownHostException("unverified_virtual_image_host");
      return picture;
    });
    var consumer=new GenerationTaskConsumer(mock(StreamPublisher.class),mock(ConsumerLease.class),inbox,jdbc,
        json,provider,storage,cipher,settlement,tx);
    Map<Object,Object> values=Map.of("event_id",UUID.randomUUID().toString(),"event_type","generation.task.queued",
        "payload","{\"taskId\":\""+id+"\"}");
    var event=StreamRecords.newRecord().in("test-stream").ofMap(values).withId(RecordId.of("1-0"));
    try {
      consumer.process(event);
      consumer.process(event); // redelivery after transition must not dispatch another request
    } finally { consumer.shutdownWorkers(); }
    assertEquals(1,posts.get());
    assertEquals(reset?0:1,gets.get());
    assertEquals(1,number(id,"select count(*) from task_attempts where task_id=?"));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
  void resetIsNotAnAcknowledgedResultOrPermissionToPostAgain(boolean afterHeaders) {
    var id=task(2,true);
    dispatch(id,false,true,afterHeaders);
    assertEquals("reconciliation_required",status(id));
    var attempt=jdbc.queryForMap("select * from task_attempts where task_id=?",id);
    assertEquals("unknown",attempt.get("lifecycle_state"));
    assertNull(attempt.get("response_received_at"));
    assertNull(attempt.get("upstream_image_count"));
    assertEquals(afterHeaders?200:null,attempt.get("response_status"));
    assertEquals(afterHeaders?"rid-test":null,attempt.get("upstream_request_id"));
    assertEquals("image_transport:"+(afterHeaders?"read_body":"await_headers")+":reset",attempt.get("error_message"));
    String reason=jdbc.queryForObject("select failure_reason from generation_tasks where id=?",String.class,id);
    assertTrue(reason.contains(afterHeaders?"未读完结果":"未收到上游最终响应"));
    assertTrue(reason.contains("连接被重置"));
    assertFalse((reason+attempt).contains("private-value"));
    assertEquals(0,number(id,"select count(*) from generation_image_receipts where task_id=?"));
    expire(id);
    worker((uri,ms)->fail("no result link")).run(id);
    assertEquals("unit",assertThrows(Blocked.class,()->service.automatic(id)).kind());
    assertEquals("reconciliation_required",status(id));
    assertEquals(0,number(id,"select charged_points from generation_tasks where id=?"));
    assertEquals(2,number(id,"select frozen_points from credit_accounts where user_id=(select user_id from generation_tasks where id=?)"));
    assertEquals(1,number(id,"select count(*) from credit_transactions where task_id=?"));
  }

  @Test void encryptedBeforeGetAndRecoveryKeepsReviewAndChargesOnce() {
    var id=task(1,true);
    dispatch(id,true);
    assertEquals("reconciliation_required",status(id));
    assertEquals("dns_virtual",receipt(id).get("failure_code"));
    assertEquals(Outcome.WAITING,service.automatic(id));
    worker((uri,ms)->fail("too early")).run(id);
    ready(id);
    var gets=new AtomicInteger();
    worker((uri,ms)->{assertEquals(URL,uri.toString()); gets.incrementAndGet();return picture;}).run(id);
    worker((uri,ms)->fail("no duplicate GET")).run(id);
    assertEquals(1,gets.get());
    assertNull(receipt(id).get("encrypted_result"));
    assertEquals(Outcome.RECOVERED,service.automatic(id));
    assertEquals("reviewing",status(id));
    assertEquals(0,number(id,"select charged_points from generation_tasks where id=?"));
    assertEquals(1,number(id,"select count(*) from generation_assets where task_id=? and review_status='pending'"));
    jdbc.update("update generation_assets set review_status='approved',reviewed_at=now() where task_id=?",id);
    tx.executeWithoutResult(ignored->settlement.settleReviewed(id));
    assertEquals(Outcome.ALREADY_HANDLED,service.automatic(id));
    assertEquals("succeeded",status(id));
    assertEquals(1,number(id,"select sum(points) from credit_transactions where task_id=? and type='charge'"));
  }

  @Test void normalResultPurgesReceiptAndDuplicatesDoNothing() {
    var id=task(1,true);
    dispatch(id,false);
    assertEquals("reviewing",status(id));
    assertEquals(0,number(id,"select count(*) from generation_image_receipts where task_id=?"));
    assertEquals(1,number(id,"select count(*) from generation_assets where task_id=?"));
    assertEquals(Outcome.ALREADY_HANDLED,service.automatic(id));
  }

  @Test void threeFailedGetsThenExpiryClosesOnlyAcknowledgedUnitAndReleasesOnce() {
    var id=task(3,true);
    dispatch(id,true);
    var calls=new AtomicInteger();
    var recovery=worker((uri,ms)->{calls.incrementAndGet();throw new IOException("image_download_http_403");});
    for (int i=0;i<4;i++) {
      ready(id);
      recovery.run(id);
      assertEquals(Outcome.WAITING,service.automatic(id));
    }
    assertEquals(3,calls.get());
    assertEquals("http_403",receipt(id).get("failure_code"));
    assertEquals(0,number(id,"select count(*) from credit_transactions where task_id=? and type='release'"));
    expire(id);
    recovery.run(id);
    assertEquals("expired",receipt(id).get("state"));
    assertNull(receipt(id).get("encrypted_result"));
    assertEquals(Outcome.RELEASED,service.automatic(id));
    assertEquals(Outcome.ALREADY_HANDLED,service.automatic(id));
    assertEquals("failed",status(id));
    assertEquals(1,number(id,"select count(*) from generation_image_units where task_id=? and state='failed'"));
    assertEquals(2,number(id,"select count(*) from generation_image_units where task_id=? and state='cancelled'"));
    assertEquals(3,number(id,"select sum(points) from credit_transactions where task_id=? and type='release'"));
    assertEquals(0,number(id,"select charged_points from generation_tasks where id=?"));
    assertEquals(1,number(id,"select count(*) from task_attempts where task_id=?"));
  }

  @Test void oldSuccessStatusWithoutReceiptCannotAutomaticallySettleAnUnknownUnit() {
    var id=task(1,true);
    dispatch(id,true);
    jdbc.update("delete from generation_image_receipts where task_id=?",id);
    expire(id);
    worker((uri,ms)->fail("no link")).run(id);
    assertEquals("unit",assertThrows(Blocked.class,()->service.automatic(id)).kind());
    assertEquals("reconciliation_required",status(id));
    assertEquals(1,number(id,"select count(*) from credit_transactions where task_id=?"));
  }

  @Test void competingWorkersAndReleaseCannotRaceAnActiveDownload() throws Exception {
    var id=task(1,true);
    dispatch(id,true);
    ready(id);
    var start=new CountDownLatch(1);
    var resume=new CountDownLatch(1);
    var gets=new AtomicInteger();
    try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
      var first=pool.submit(()->worker((uri,ms)->{
        gets.incrementAndGet();start.countDown();assertTrue(resume.await(8,TimeUnit.SECONDS));return picture;
      }).run(id));
      try {
        assertTrue(start.await(4,TimeUnit.SECONDS));
        expire(id);
        worker((uri,ms)->{gets.incrementAndGet();return picture;}).run(id);
        assertEquals("fetching",receipt(id).get("state"));
        assertEquals(Outcome.WAITING,service.automatic(id));
        var user=jdbc.queryForObject("select user_id from generation_tasks where id=?",UUID.class,id);
        var decision=new GenerationReconciliationService.Decision(user,1,"test","fixture");
        assertThrows(Blocked.class,()->service.manual(id,decision));
      } finally { resume.countDown(); }
      first.get(5,TimeUnit.SECONDS);
    }
    assertEquals(1,gets.get());
    assertEquals(Outcome.RECOVERED,service.automatic(id));
    assertEquals("reviewing",status(id));
  }

  @Test void expiredWorkerLeaseCanResumeEvenAfterLastAttemptCrashed() {
    var id=task(1,true);
    dispatch(id,true);
    jdbc.update("""
        update generation_image_receipts set state='fetching',auto_tries=3,lease=gen_random_uuid(),
          lease_until=now()-interval '1 second' where task_id=?
        """,id);
    var gets=new AtomicInteger();
    var recovery=worker((uri,ms)->{gets.incrementAndGet();return picture;});
    recovery.run(id);
    assertEquals("waiting",receipt(id).get("state"));
    assertNull(receipt(id).get("lease"));
    assertEquals(0,gets.get());
    jdbc.update("""
        update generation_image_receipts set state='queued',requested_by='test',requested_at=now(),manual_tries=1
        where task_id=?
        """,id);
    recovery.run(id);
    assertEquals(1,gets.get());
    assertEquals(Outcome.RECOVERED,service.automatic(id));
    assertEquals(3,((Number)receipt(id).get("auto_tries")).intValue());
  }

  @Test void partialBatchOnlyDownloadsMissingIndexesAndDoesNotWaitForUnreturnedOutputs() {
    var id=task(3,false);
    var token=jdbc.queryForObject("select claim_token from generation_tasks where id=?",UUID.class,id);
    jdbc.update("""
        insert into task_attempts(task_id,attempt_no,node_role,provider_code,provider_model_id,request_snapshot,lifecycle_state)
        values(?,1,'primary','test','gpt-image-2','{}','started')
        """,id);
    ImageResultReceipt.sink(jdbc,tx,cipher,json,id,token,1,null,"gpt_image_2","2048x2048","png")
        .received(200,"test",List.of(URL,URL+"2"));
    files.put(GenerationTaskConsumer.assetKey(id,0,"image/png"),picture);
    jdbc.update("update generation_tasks set status='reconciliation_required',claim_token=null where id=?",id);
    GenerationReconciliationService.schedule(jdbc,id,false);
    var gets=new ArrayList<String>();
    worker((uri,ms)->{gets.add(uri.toString());return picture;}).run(id);
    assertEquals(List.of(URL+"2"),gets);
    assertEquals(Outcome.RECOVERED,service.automatic(id));
    assertEquals(2,number(id,"select count(*) from generation_assets where task_id=? and review_status='pending'"));
    assertEquals("reviewing",status(id));
  }

  @Test void receiptForAnotherTaskNeverTriggersGetAndCorrectReceiptCanStillBeRecovered() {
    var first=task(1,true);
    var second=task(1,true);
    dispatch(first,true);
    dispatch(second,true);
    var saved=receipt(first).get("encrypted_result");
    jdbc.update("update generation_image_receipts set encrypted_result=? where task_id=?",
        receipt(second).get("encrypted_result"),first);
    ready(first);
    worker((uri,ms)->fail("wrong task")).run(first);
    assertEquals("receipt",receipt(first).get("failure_code"));
    assertEquals(Outcome.WAITING,service.automatic(first));
    assertEquals(1,number(first,"select count(*) from credit_transactions where task_id=?"));
    jdbc.update("update generation_image_receipts set encrypted_result=? where task_id=?",saved,first);
    ready(first);
    worker((uri,ms)->picture).run(first);
    assertEquals(Outcome.RECOVERED,service.automatic(first));
    assertEquals("reconciliation_required",status(second));
    assertEquals(0,number(second,"select count(*) from generation_assets where task_id=?"));
  }

  @Test void missingStoredObjectAfterDownloadCannotBeReleasedEvenManually() {
    var id=task(1,true);
    dispatch(id,true);
    ready(id);
    worker((uri,ms)->picture).run(id);
    assertEquals("downloaded",receipt(id).get("state"));
    String key=GenerationTaskConsumer.assetKey(id,0,"image/png");
    var bytes=files.remove(key);
    assertNotNull(bytes);
    expire(id);
    var user=jdbc.queryForObject("select user_id from generation_tasks where id=?",UUID.class,id);
    var decision=new GenerationReconciliationService.Decision(user,1,"test","fixture");
    assertThrows(Blocked.class,()->service.manual(id,decision));
    assertThrows(Blocked.class,()->service.automatic(id));
    assertEquals("reconciliation_required",status(id));
    assertEquals(1,number(id,"select count(*) from credit_transactions where task_id=?"));
    files.put(key,bytes);
    assertEquals(Outcome.RECOVERED,service.automatic(id));
    assertEquals("reviewing",status(id));
  }

  @Test void crashAfterReceiptCommitBeforeFirstGetDoesNotLoseTheAcknowledgement() {
    var id=task(1,true);
    var lease=UUID.randomUUID();
    jdbc.update("update generation_tasks set status='running',claim_token=?,claimed_at=now() where id=?",lease,id);
    jdbc.update("""
        insert into task_attempts(task_id,attempt_no,unit_index,node_role,provider_code,provider_model_id,request_snapshot,lifecycle_state)
        values(?,1,0,'primary','test','fixture','{}','started')
        """,id);
    var units=new OrderedImageUnits(jdbc,tx,storage,settlement);
    units.start(id,0,1,lease);
    ImageResultReceipt.sink(jdbc,tx,cipher,json,id,lease,1,0,"relay_image_2k","auto","png")
        .received(200,"test",List.of(URL));
    tx.executeWithoutResult(ignored->units.stale(id));
    assertEquals("reconciliation_required",status(id));
    worker((uri,ms)->picture).run(id);
    assertEquals(Outcome.RECOVERED,service.automatic(id));
    assertEquals("reviewing",status(id));
    assertEquals(1,number(id,"select count(*) from task_attempts where task_id=?"));
    assertEquals(0,number(id,"select charged_points from generation_tasks where id=?"));
  }
}
