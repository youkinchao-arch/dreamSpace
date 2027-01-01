package com.dreamspace.worker;

import static org.junit.jupiter.api.Assertions.*;

import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
class TagAnalysisJobPostgresTest {
  private final String schema = "ds_tags_" + UUID.randomUUID().toString().replace("-", "");
  private final String secret = Base64.getEncoder().encodeToString(new byte[32]);
  private final ObjectMapper json = new ObjectMapper();
  private final AtomicInteger calls = new AtomicInteger();
  private final AtomicReference<String> body = new AtomicReference<>();
  private final AtomicReference<String> chatResult = new AtomicReference<>(
      "{\"title\":\"海上的第一缕晨光\",\"tags\":[\"日出\",\"海边\",\"油画\"]}");
  private final AtomicInteger code = new AtomicInteger(200);
  private JdbcTemplate root, jdbc;
  private HttpServer server;
  private TagAnalysisJob worker;
  private final CountDownLatch entered = new CountDownLatch(1);
  private volatile CountDownLatch paused = new CountDownLatch(0);

  @BeforeEach void setup() throws Exception {
    String url = System.getenv("DS_TEST_DATABASE_URL");
    String user = System.getenv("DS_TEST_DATABASE_USER"), password = System.getenv("DS_TEST_DATABASE_PASSWORD");
    root = new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    root.execute("create schema "+schema);
    jdbc = new JdbcTemplate(new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,password));
    jdbc.execute("""
        create table generation_tasks(id uuid primary key, prompt text, status text, is_private boolean default false, media_type text default 'image',
           deleted_at timestamptz, created_at timestamptz default now(), charged_points bigint default 12);
        create table generation_assets(task_id uuid, review_status text, storage_deleted_at timestamptz);
        create table generation_privacy_audits(task_id uuid, is_private boolean);
        """);
    Path base = Path.of("").toAbsolutePath();
    while (!Files.isDirectory(base.resolve("database/migrations"))) base = base.getParent();
    for (String migration : List.of("V34__generation_task_lifecycle_events.sql","V51__ai_tag_model_and_generation_tags.sql",
        "V52__multi_ai_tag_models.sql","V56__generation_tag_analysis.sql","V57__tag_analysis_responses_protocol.sql",
        "V58__artwork_analysis_title.sql"))
      jdbc.execute(Files.readString(base.resolve("database/migrations").resolve(migration)));
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/responses", exchange -> {
      try (exchange) {
        calls.incrementAndGet();
        body.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        entered.countDown();
        try { paused.await(8,TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        int status = "Bearer local-test".equals(exchange.getRequestHeaders().getFirst("Authorization")) ? code.get() : 401;
        byte[] reply = json.writeValueAsBytes(status == 200
            ? Map.of("status","completed","output",List.of(Map.of("type","message","role","assistant","content",
                List.of(Map.of("type","output_text","text","{\"title\":\"月色入湖\",\"tags\":[\"湖畔\",\"月色\",\"水墨\"]}")))))
            : Map.of("error",Map.of("code","client_not_allowed","message","private text")));
        exchange.sendResponseHeaders(status,reply.length);
        exchange.getResponseBody().write(reply);
      }
    });
    server.createContext("/v1/chat/completions", exchange -> {
      try (exchange) {
        calls.incrementAndGet();
        body.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        entered.countDown();
        try { paused.await(8,TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        var reply = json.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",
            Map.of("content",chatResult.get())))));
        int status = "Bearer local-test".equals(exchange.getRequestHeaders().getFirst("Authorization")) ? code.get() : 403;
        exchange.sendResponseHeaders(status,reply.length);
        exchange.getResponseBody().write(reply);
      }
    });
    server.start();
    worker = new TagAnalysisJob(jdbc,secret,"");
    jdbc.update("""
        update ai_tag_model_configs set status='active', provider_model_id='tag-test',
        base_url=?,encrypted_api_key=?,timeout_ms=5000,max_retries=1
        ""","http://127.0.0.1:"+server.getAddress().getPort(),new CredentialCipher(secret).encrypt("local-test"));
  }

  @AfterEach void cleanup() {
    paused.countDown();
    if (worker != null) worker.close();
    if (server != null) server.stop(0);
    if (root != null) root.execute("drop schema "+schema+" cascade");
  }

  private void enable() {
    jdbc.update("update system_tag_analysis_settings set enabled=true,version=version+1,updated_at=clock_timestamp()");
  }
  private UUID task(String status, boolean privacy, String... reviews) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into generation_tasks(id,prompt,status,is_private) values(?,'original  #海边',?,?)",id,status,privacy);
    for (String review : reviews) jdbc.update("insert into generation_assets(task_id,review_status) values(?,?)",id,review);
    return id;
  }
  private String state(UUID id) {
    return jdbc.queryForObject("select status from generation_tag_analyses where task_id=?",String.class,id);
  }

  @Test void onlyNewVisibleApprovedGenerationsUseTheOriginalPromptOnceEvenAcrossWorkerRestarts() throws Exception {
    task("succeeded",false,"approved");
    worker.process();
    assertEquals(0,calls.get());
    enable();
    task("succeeded",true,"approved");
    task("rejected",false,"rejected");
    task("succeeded",false,"pending");
    task("failed",false,"approved");
    // Even a non-private clip fixture must never be sent to an image tag model.
    UUID clip = task("succeeded",false,"approved");
    jdbc.update("update generation_tasks set media_type='video' where id=?",clip);
    UUID deleted = task("succeeded",false,"approved");
    jdbc.update("update generation_tasks set deleted_at=now() where id=?",deleted);
    UUID cleared = task("succeeded",false,"approved");
    jdbc.update("update generation_assets set storage_deleted_at=now() where task_id=?",cleared);
    UUID ok = task("partially_succeeded",false,"approved","approved","rejected");
    worker.process();
    var second = new TagAnalysisJob(jdbc,secret,"");
    try { second.process(); } finally { second.close(); }
    assertEquals(1,calls.get());
    assertEquals("succeeded",state(ok));
    assertEquals(1,jdbc.queryForObject("select count(*) from generation_tag_analyses",Integer.class));
    assertEquals("海上的第一缕晨光",jdbc.queryForObject("select title from generation_tag_analyses",String.class));
    assertEquals("{日出,海边,油画}",jdbc.queryForObject("select tags::text from generation_tag_analyses",String.class));
    var sent = json.readTree(body.get());
    assertEquals("tag-test",sent.path("model").asText());
    assertTrue(sent.at("/messages/0/content").asText().contains("标题"));
    assertTrue(sent.at("/messages/0/content").asText().contains("15"));
    assertEquals("original  #海边",sent.at("/messages/1/content").asText());
    assertFalse(body.get().contains(ok.toString()));
    assertEquals(12,jdbc.queryForObject("select charged_points from generation_tasks where id=?",Integer.class,ok));
    assertEquals(0,jdbc.queryForObject("select count(*) from generation_task_tags",Integer.class));
    assertEquals(5,jdbc.queryForObject("select count(*) from inspiration_tags",Integer.class));
  }

  @Test void responsesDispatchesOncePerTaskWithoutChangingPrivacyPromptOrCredits() throws Exception {
    jdbc.update("update ai_tag_model_configs set protocol='openai_responses',version=version+1");
    enable();
    task("succeeded",true,"approved");
    UUID ok = task("succeeded",false,"approved","approved");
    worker.process();
    worker.process();
    assertEquals(1,calls.get());
    assertEquals("succeeded",state(ok));
    assertEquals("月色入湖",jdbc.queryForObject("select title from generation_tag_analyses",String.class));
    assertEquals("{湖畔,月色,水墨}",jdbc.queryForObject("select tags::text from generation_tag_analyses",String.class));
    var sent = json.readTree(body.get());
    assertEquals("tag-test",sent.path("model").asText());
    assertTrue(sent.path("instructions").asText().contains("标签"));
    assertTrue(sent.path("instructions").asText().contains("标题"));
    assertEquals("user",sent.at("/input/0/role").asText());
    assertEquals("input_text",sent.at("/input/0/content/0/type").asText());
    assertEquals("original  #海边",sent.at("/input/0/content/0/text").asText());
    assertFalse(sent.path("stream").asBoolean(true));
    assertFalse(sent.path("store").asBoolean(true));
    assertFalse(sent.has("messages"));
    assertFalse(body.get().contains(ok.toString()));
    assertEquals(12,jdbc.queryForObject("select charged_points from generation_tasks where id=?",Integer.class,ok));
    assertEquals(5,jdbc.queryForObject("select count(*) from inspiration_tags",Integer.class));
  }

  @Test void noExtraCallsForMissingOrInvalidTitlesAndNoBackfillOfCompletedAnalyses() throws Exception {
    enable();
    for (String result : List.of("[\"雪景\",\"风光\",\"日出\"]",
        json.writeValueAsString(Map.of("title","长".repeat(16),"tags",List.of("雪景","风光","日出"))))) {
      chatResult.set(result);
      var id = task("succeeded",false,"approved","approved");
      worker.process();
      assertEquals("succeeded",state(id));
      assertNull(jdbc.queryForObject("select title from generation_tag_analyses where task_id=?",String.class,id));
      assertEquals(3,jdbc.queryForObject("select cardinality(tags) from generation_tag_analyses where task_id=?",Integer.class,id));
    }
    var restarted = new TagAnalysisJob(jdbc,secret,"");
    try { restarted.process(); } finally { restarted.close(); }
    assertEquals(2,calls.get());
    assertEquals(2,jdbc.queryForObject("select count(*) from generation_tag_analyses where attempts=1",Integer.class));
  }

  @Test void restrictedClientDoesNotRetryOrFallBackToChat() {
    jdbc.update("update ai_tag_model_configs set protocol='openai_responses',max_retries=5");
    enable();
    code.set(403);
    UUID denied = task("succeeded",false,"approved");
    worker.process();
    jdbc.update("update generation_tag_analyses set due_at=now()");
    worker.process();
    assertEquals(1,calls.get());
    assertEquals("failed",state(denied));
    assertEquals("CLIENT_NOT_ALLOWED",jdbc.queryForObject("select failure_code from generation_tag_analyses",String.class));
    assertEquals(0,jdbc.queryForObject("select cardinality(tags) from generation_tag_analyses",Integer.class));
  }

  @Test void makingAPrivateTaskVisibleLaterDoesNotSendItsPromptEvenAfterRestart() {
    enable();
    UUID hidden = task("succeeded",true,"approved");
    worker.process();
    jdbc.update("update generation_tasks set is_private=false where id=?",hidden);
    jdbc.update("insert into generation_privacy_audits values(?,false)",hidden);
    var other = new TagAnalysisJob(jdbc,secret,"");
    try { other.process(); } finally { other.close(); }
    assertEquals(0,calls.get());
    assertEquals(0,jdbc.queryForObject("select count(*) from generation_tag_analyses",Integer.class));
  }

  @Test void retriesOnlyTransientFailuresAndHonorsLimitsAndTurnOff() {
    enable(); code.set(503);
    UUID id = task("succeeded",false,"approved");
    worker.process();
    assertEquals("pending",state(id));
    jdbc.update("update generation_tag_analyses set due_at=now()");
    worker.process();
    assertEquals("failed",state(id));
    assertEquals(2,calls.get());
    code.set(401);
    UUID denied = task("succeeded",false,"approved");
    worker.process();
    assertEquals("failed",state(denied));
    code.set(429);
    UUID limited = task("succeeded",false,"approved");
    worker.process();
    assertEquals("pending",state(limited));
    jdbc.update("update system_tag_analysis_settings set enabled=false,version=version+1");
    jdbc.update("update generation_tag_analyses set due_at=now()");
    worker.process();
    enable();
    worker.process();
    assertEquals("skipped",state(limited));
    assertEquals(4,calls.get());
  }

  @ParameterizedTest @ValueSource(strings = {"openai_chat","openai_responses"})
  void concurrentClaimsAndLatePrivateResponsesCannotDuplicateOrPublishResults(String protocol) throws Exception {
    jdbc.update("update ai_tag_model_configs set protocol=?",protocol);
    enable();
    UUID id = task("succeeded",false,"approved","approved");
    paused = new CountDownLatch(1);
    var other = new TagAnalysisJob(jdbc,secret,"");
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = threads.submit(worker::process);
      try {
        if (!entered.await(4,TimeUnit.SECONDS)) { first.get(); fail("No request"); }
        other.process();
        assertEquals(1,calls.get());
        jdbc.update("update generation_tasks set is_private=true where id=?",id);
      } finally { paused.countDown(); }
      first.get();
      assertEquals("skipped",state(id));
      assertNull(jdbc.queryForObject("select title from generation_tag_analyses where task_id=?",String.class,id));
      assertEquals(0,jdbc.queryForObject("select cardinality(tags) from generation_tag_analyses",Integer.class));
    } finally { other.close(); }
  }

  @ParameterizedTest @ValueSource(strings = {"openai_chat","openai_responses"})
  void expiredClaimIsRecoverableAndClosedEpochDropsLateResponses(String protocol) throws Exception {
    jdbc.update("update ai_tag_model_configs set protocol=?",protocol);
    enable();
    UUID id = task("reviewing",false,"approved");
    worker.process();
    assertEquals(0,calls.get());
    jdbc.update("update generation_tasks set status='succeeded' where id=?",id);
    jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version,status,attempts,claim_token,due_at)
        values(?,2,'running',1,?,now()-interval '1 minute')
        """, id, UUID.randomUUID());
    paused = new CountDownLatch(1);
    try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = threads.submit(worker::process);
      try {
        if (!entered.await(4,TimeUnit.SECONDS)) { first.get(); fail("No retry"); }
        jdbc.update("update system_tag_analysis_settings set enabled=false,version=version+1");
      } finally { paused.countDown(); }
      first.get();
      assertEquals("skipped",state(id));
      assertNull(jdbc.queryForObject("select title from generation_tag_analyses where task_id=?",String.class,id));
      assertEquals(1,calls.get());
    }
  }
}
