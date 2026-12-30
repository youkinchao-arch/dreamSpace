package com.dreamspace.admin.models;

import static org.junit.jupiter.api.Assertions.*;

import com.dreamspace.admin.models.AiTagModelAdminController.AiTagModelConfigRequest;
import com.dreamspace.admin.models.AiTagModelAdminController.ProbeRequest;
import com.dreamspace.admin.settings.TagAnalysisSettingsAdminController;
import com.dreamspace.admin.settings.TagAnalysisSettingsAdminController.TagAnalysisSettingsRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
class TagProtocolPostgresTest {
  private final String schema = "ds_tag_config_" + UUID.randomUUID().toString().replace("-", "");
  private JdbcTemplate root, jdbc;
  private TransactionTemplate tx;
  private AiTagModelAdminController models;
  private TagAnalysisSettingsAdminController settings;

  @BeforeEach void setup() throws Exception {
    String url = System.getenv("DS_TEST_DATABASE_URL");
    String user = System.getenv("DS_TEST_DATABASE_USER"), password = System.getenv("DS_TEST_DATABASE_PASSWORD");
    root = new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    root.execute("create schema " + schema);
    var source = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,user,password);
    jdbc = new JdbcTemplate(source);
    tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    jdbc.execute("create table generation_tasks(id uuid primary key)");
    Path base = Path.of("").toAbsolutePath();
    while (!Files.isDirectory(base.resolve("database/migrations"))) base = base.getParent();
    for (String name : List.of("V51__ai_tag_model_and_generation_tags.sql","V52__multi_ai_tag_models.sql",
        "V57__tag_analysis_responses_protocol.sql")) {
      jdbc.execute(Files.readString(base.resolve("database/migrations").resolve(name)));
    }
    models = new AiTagModelAdminController(jdbc,Base64.getEncoder().encodeToString(new byte[32]),"");
    settings = new TagAnalysisSettingsAdminController(jdbc);
  }

  @AfterEach void cleanup() {
    if (root != null) root.execute("drop schema " + schema + " cascade");
  }

  private AiTagModelConfigRequest config(String code, String protocol, String url, String key, boolean enabled, Long version) {
    return new AiTagModelConfigRequest("标签模型",code,"fixture","样例","sample-model",
        protocol,url,key,5000,1,enabled,version);
  }

  @Test void protocolOnlyEditsKeepTheExactCiphertextAndAuditBothDirections() {
    String base = "https://example.invalid";
    var model = tx.execute(s -> models.createConfig(config("chat","openai_chat",base,"test-chat",true,null),"admin"));
    tx.execute(s -> settings.save(new TagAnalysisSettingsRequest(true,1L),"admin"));
    String key = jdbc.queryForObject("select encrypted_api_key from ai_tag_model_configs where id=?",String.class,model.id());
    long version = model.version();
    for (var protocol : List.of("openai_responses","openai_chat")) {
      var change = config("chat",protocol,base + "/",protocol.equals("openai_chat") ? null : "",true,version);
      var updated = tx.execute(s -> models.updateConfig(model.id(),change,"admin"));
      assertEquals(++version,updated.version());
      assertEquals(protocol,updated.protocol());
      assertEquals(base,updated.baseUrl());
      assertEquals("active",updated.status());
      assertTrue(updated.keyConfigured() && updated.configured());
      assertTrue(settings.get().enabled() && settings.get().available());
      assertEquals(protocol,models.get().protocol());
      assertTrue(jdbc.queryForObject("""
          select a.encrypted_api_key=? and b.encrypted_api_key=?
          from ai_tag_model_configs a cross join ai_tag_model_config b where a.id=? and b.id=1
          """,Boolean.class,key,key,model.id()));
      assertEquals(409,assertThrows(ResponseStatusException.class, () -> tx.execute(
          s -> models.updateConfig(model.id(),change,"admin"))).getStatusCode().value());
    }
    assertEquals(2,jdbc.queryForObject("""
        select count(*) from ai_tag_model_configs_audits
        where model_id=? and before_state->>'protocol' <> after_state->>'protocol'
        """,Integer.class,model.id()));
    assertEquals(0,jdbc.queryForObject("""
        select count(*) from ai_tag_model_configs_audits
        where concat(before_state,after_state) ~ 'test-chat|encrypted_api_key'
           or position(? in concat(before_state,after_state))>0
        """,Integer.class,key));
  }

  @Test void keyReuseDoesNotCrossProviderUrlOrCustomProtocolBoundaries() {
    String base = "https://example.invalid/proxy/v1";
    var model = tx.execute(s -> models.createConfig(config("chat","openai_chat",base,"test-chat",false,null),"admin"));
    for (var change : List.of(
        new AiTagModelConfigRequest("标签模型","chat","other","样例","sample-model",
            "openai_responses",base,"",5000,1,false,1L),
        config("chat","openai_responses",base+"/other","",false,1L),
        config("chat","openai_responses","https://other.invalid/proxy/v1",null,false,1L),
        config("chat","custom",base," ",false,1L))) {
      assertEquals(400,assertThrows(ResponseStatusException.class, () -> tx.execute(
          s -> models.updateConfig(model.id(),change,"admin"))).getStatusCode().value());
    }
    var custom = tx.execute(s -> models.updateConfig(model.id(),
        config("chat","custom",base,"new-custom-key",false,1L),"admin"));
    assertEquals(400,assertThrows(ResponseStatusException.class, () -> tx.execute(s -> models.updateConfig(
        model.id(),config("chat","openai_chat",base,null,false,custom.version()),"admin"))).getStatusCode().value());
    assertEquals(2,jdbc.queryForObject("select count(*) from ai_tag_model_configs_audits",Integer.class));
    assertEquals("custom",models.listConfigs().stream().filter(m -> m.id().equals(model.id())).findFirst().orElseThrow().protocol());
  }

  @Test void explicitKeyReplacementKeepsOneActiveAndUpdatesTheLegacyMirrorAtomically() {
    String base = "https://example.invalid/v1";
    var chat = tx.execute(s -> models.createConfig(config("chat","openai_chat",base,"test-chat",true,null),"admin"));
    tx.execute(s -> settings.save(new TagAnalysisSettingsRequest(true,1L),"admin"));
    var responses = tx.execute(s -> models.createConfig(
        config("response","openai_responses",base,"test-responses",true,null),"admin"));
    assertTrue(settings.get().enabled() && settings.get().available());
    assertEquals("openai_responses",models.get().protocol());
    assertEquals(List.of(responses.id()),models.listConfigs().stream().filter(m -> m.status().equals("active"))
        .map(AiTagModelAdminController.AiTagModelConfigView::id).toList());
    assertEquals("disabled",models.listConfigs().stream().filter(m -> m.id().equals(chat.id())).findFirst().orElseThrow().status());
    for (var invalid : List.of(config("response","openai_chat",base+"/proxy","",true,1L),
        config("response","openai_responses",base+"/chat/completions","test-responses",true,1L),
        config("response","custom",base,"test-responses",true,1L),
        config("response","openai_chat",base,"test-chat",true,99L))) {
      assertThrows(ResponseStatusException.class, () -> tx.execute(
          s -> models.updateConfig(responses.id(),invalid,"admin")));
    }
    assertEquals("openai_responses",models.get().protocol());
    assertEquals(2,jdbc.queryForObject("select count(*) from ai_tag_model_configs_audits",Integer.class));
    var changed = tx.execute(s -> models.updateConfig(responses.id(),
        config("response","openai_chat",base,"test-new-key",true,1L),"admin"));
    assertEquals(2L,changed.version());
    assertEquals("openai_chat",models.get().protocol());
    assertTrue(settings.get().enabled());
    assertTrue(jdbc.queryForObject("""
        select a.encrypted_api_key=b.encrypted_api_key and a.encrypted_api_key <> 'test-new-key'
        from ai_tag_model_config a cross join ai_tag_model_configs b where b.status='active'
        """,Boolean.class));
    assertEquals(0,jdbc.queryForObject("""
        select count(*) from ai_tag_model_configs_audits
        where concat(before_state,after_state) ~ 'test-(chat|responses|new-key)|encrypted_api_key'
        """,Integer.class));
  }

  @Test void staleEndpointCannotDisplaceTheWorkingModel() {
    String base = "https://example.invalid/v1";
    var live = tx.execute(s -> models.createConfig(config("live","openai_responses",base,"key-1",true,null),"admin"));
    var stale = tx.execute(s -> models.createConfig(config("stale","openai_chat",base,"key-2",false,null),"admin"));
    tx.execute(s -> settings.save(new TagAnalysisSettingsRequest(true,1L),"admin"));
    jdbc.update("update ai_tag_model_configs set base_url=? where id=?",base+"/responses",stale.id());
    assertThrows(ResponseStatusException.class, () -> tx.execute(s -> models.toggleConfig(stale.id(),
        new AiTagModelAdminController.ToggleConfigRequest(true,1L),"admin")));
    assertEquals(live.id(),jdbc.queryForObject("select id from ai_tag_model_configs where status='active'",UUID.class));
    assertTrue(settings.get().enabled() && settings.get().available());
    assertEquals("openai_responses",models.get().protocol());
  }

  @ParameterizedTest @ValueSource(strings = {"openai_chat","openai_responses"})
  void deletingADisabledModelPreservesHistoryAndTheActiveModel(String protocol) {
    String base = "https://example.invalid/v1";
    var active = tx.execute(s -> models.createConfig(config("live","openai_responses",base,"live-key",true,null),"admin"));
    tx.execute(s -> settings.save(new TagAnalysisSettingsRequest(true,1L),"admin"));
    var old = tx.execute(s -> models.createConfig(config("old",protocol,base,"old-key",false,null),"admin"));
    tx.executeWithoutResult(s -> models.deleteConfig(old.id(),"editor"));
    assertFalse(models.listConfigs().stream().anyMatch(m -> m.id().equals(old.id())));
    assertTrue(models.listConfigs().contains(active));
    assertEquals("openai_responses",models.get().protocol());
    assertTrue(settings.get().enabled() && settings.get().available());
    var duplicate = assertThrows(ResponseStatusException.class, () ->
        tx.executeWithoutResult(s -> models.deleteConfig(old.id(),"editor")));
    assertEquals(404,duplicate.getStatusCode().value());
    assertTrue(jdbc.queryForObject("""
        select count(*)=2 and bool_and(model_id is null)
          and count(*) filter(where after_state->>'deleted'='true' and changed_by='editor'
            and after_state->>'modelCode'='old' and before_state->>'protocol'=?)=1
          and bool_and(concat(before_state,after_state) !~ 'old-key|encrypted_api_key')
        from ai_tag_model_configs_audits where model_code='old'
        """,Boolean.class,protocol));
  }

  @Test void auditFailureAndDeleteFailureBothRollBack() {
    var old = tx.execute(s -> models.createConfig(
        config("old","openai_chat","https://example.invalid/v1","sample-key",false,null),"admin"));
    var mirror = models.get();
    Runnable verifyRollback = () -> {
      assertThrows(DataIntegrityViolationException.class, () ->
          tx.executeWithoutResult(s -> models.deleteConfig(old.id(),"admin")));
      assertTrue(models.listConfigs().contains(old));
      assertEquals(mirror,models.get());
      assertEquals(1,jdbc.queryForObject("select count(*) from ai_tag_model_configs_audits where model_id=?",Integer.class,old.id()));
      assertEquals(1,jdbc.queryForObject("select count(*) from ai_tag_model_configs_audits",Integer.class));
    };
    jdbc.execute("alter table ai_tag_model_configs_audits add constraint deny_delete_audit check (not jsonb_exists(after_state,'deleted'))");
    verifyRollback.run();
    jdbc.execute("alter table ai_tag_model_configs_audits drop constraint deny_delete_audit");
    jdbc.execute("create table deletion_guard (model_id uuid references ai_tag_model_configs(id))");
    jdbc.update("insert into deletion_guard values(?)",old.id());
    verifyRollback.run();
  }

  @Test void probeUsesOnlyTheSavedProtocolAndSampleEvenWhenDisabled() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    var json = new ObjectMapper();
    var calls = new AtomicInteger();
    var seen = new AtomicReference<String>();
    server.createContext("/edge/v1/responses", exchange -> {
      try (exchange) {
        calls.incrementAndGet();
        var request = json.readTree(exchange.getRequestBody());
        seen.set(request.at("/input/0/content/0/text").asText());
        byte[] data = json.writeValueAsBytes(Map.of("output",List.of(Map.of("type","message","role","assistant",
            "content",List.of(Map.of("type","output_text","text","[\"橘猫\",\"水彩\",\"晨光\"]"))))));
        exchange.sendResponseHeaders(200,data.length);
        exchange.getResponseBody().write(data);
      }
    });
    server.start();
    try {
      String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/edge/v1/responses/";
      var saved = tx.execute(s -> models.createConfig(
          config("sample","openai_responses",url,"test-key",false,null),"admin"));
      assertThrows(ResponseStatusException.class, () -> models.testConfig(saved.id(),new ProbeRequest(2L)));
      var result = models.testConfig(saved.id(),new ProbeRequest(saved.version()));
      assertEquals(1,calls.get());
      assertEquals(result.sample(),seen.get());
      assertTrue(result.sample().startsWith("一只橘猫"));
      assertEquals(List.of("橘猫","水彩","晨光"),result.tags());
      assertFalse(settings.get().enabled());
      assertEquals("disabled",models.listConfigs().stream().filter(m -> m.id().equals(saved.id())).findFirst().orElseThrow().status());
      assertEquals(1,jdbc.queryForObject("select count(*) from ai_tag_model_configs_audits",Integer.class));
    } finally { server.stop(0); }
  }
}
