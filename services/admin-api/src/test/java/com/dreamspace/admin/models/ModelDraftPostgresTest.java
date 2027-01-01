package com.dreamspace.admin.models;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;

import com.dreamspace.shared.images.DraftPricing;
import static com.dreamspace.shared.images.ModelDraft.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ModelDraftPostgresTest {
  private static final Set<String> EDIT = Set.of("models.read","models.write");
  private static final Set<String> PRICE = Set.of("models.read","system_settings.read","system_settings.write");
  private static final Set<String> ALL = Set.of("models.read","models.write","system_settings.read","system_settings.write");
  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
  private static final String ROOT = "/api/admin/models/drafts";
  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
  private final String schema = "ds_drafts_" + UUID.randomUUID().toString().replace("-","");
  private JdbcTemplate root, db;
  private AnnotationConfigApplicationContext context;
  private ModelDraftController api;
  private MockMvc mvc;

  @Configuration(proxyBeanMethods=false) @EnableTransactionManagement
  static class Tx {
    @Bean DataSourceTransactionManager manager(JdbcTemplate db) { return new DataSourceTransactionManager(db.getDataSource()); }
  }

  @BeforeAll void setup() throws Exception {
    String url = Objects.requireNonNull(System.getenv("DS_TEST_DATABASE_URL"));
    String user = System.getenv("DS_TEST_DATABASE_USER"), password = System.getenv("DS_TEST_DATABASE_PASSWORD");
    root = new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    root.execute("create schema " + schema);
    db = new JdbcTemplate(new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,password));
    Path migrations = Path.of("../../database/migrations");
    try (var files=Files.list(migrations)) {
      for (Path file : files.filter(f->f.toString().endsWith(".sql"))
          .sorted(Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())
        db.execute(Files.readString(file).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
    }
    context = new AnnotationConfigApplicationContext();
    context.registerBean(JdbcTemplate.class,()->db);
    context.registerBean(ModelDraftController.class,()->new ModelDraftController(new DraftStore(db,json),json,KEY,""));
    context.registerBean(ModelAdminController.class,()->new ModelAdminController(db,KEY));
    context.registerBean(ImagePublicationController.class,()->new ImagePublicationController(db,json,new DraftStore(db,json),KEY,""));
    context.register(Tx.class);
    context.refresh();
    api = context.getBean(ModelDraftController.class);
    var auth = mock(AdminAuthService.class);
    for (var pair : Map.of("edit",EDIT,"price",PRICE,"all",ALL,"read",Set.of("models.read")).entrySet()) {
      when(auth.require(pair.getKey())).thenReturn(new AdminAuthService.Session(pair.getKey(),
          Instant.now().plusSeconds(1800),pair.getValue().toArray(String[]::new)));
    }
    mvc = MockMvcBuilders.standaloneSetup(api).setControllerAdvice(
        new com.dreamspace.admin.auth.AdminAuthErrorHandler(), new ModelDraftController.DraftErrors())
        .addFilters(new AdminAuthFilter(auth,db)).build();
  }

  @Test void publicationPinsCredentialsAndPricesAndNeverReplacesAnotherModel() throws Exception {
    var pub=context.getBean(ImagePublicationController.class);
    var original=sample();
    ((ObjectNode)original.get("config")).put("modelId","qwen-image-3.0-pro");
    ((ObjectNode)original.at("/config/modes/1/inputs/image")).put("max",1);
    ((com.fasterxml.jackson.databind.node.ArrayNode)original.at("/pricing/rows")).addObject()
        .put("unit","image").put("points",12).put("spec","resolution=2K");
    var payload=bytes(original);
    new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()))
        .executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var draft=api.create(ALL,"price-editor",payload);
      var ready=pub.readiness(draft.id(),ALL);
      assertTrue(ready.missing().isEmpty(),ready.missing().toString());
      var op=new PublicationStore.Change(UUID.randomUUID(),ready.revision(),0,1,"publish",false,null,null);
      var first=pub.publish(draft.id(),op,"model-editor",EDIT);
      assertEquals(first,pub.publish(draft.id(),op,"model-editor",EDIT));
      assertEquals(first.id(),first.defaultId());
      assertNull(pub.list(EDIT).items().getFirst().minimum());
      assertEquals(12,pub.list(ALL).items().getFirst().minimum());
      var oldKey=db.queryForObject("select credential_id from image_publication_nodes where publication_id=?",UUID.class,first.id());
      var edited=original.deepCopy().put("expectedVersion",1).put("requestId",UUID.randomUUID().toString())
          .put("primaryKey","isolated-replacement");
      ((ObjectNode)edited.at("/pricing/rows/1")).put("points",15);
      try { api.update(ALL,"price-editor",draft.id(),bytes(edited)); }
      catch(Exception e) { throw new AssertionError(e); }
      assertEquals(12,pub.list(ALL).items().getFirst().minimum());
      var second=pub.publish(draft.id(),new PublicationStore.Change(UUID.randomUUID(),first.revision(),1,2,
          "publish",false,null,null),"model-editor",EDIT);
      assertEquals(first.id(),second.id());
      assertEquals(15,pub.list(ALL).items().getFirst().minimum());
      assertEquals(oldKey,db.queryForObject("select credential_id from image_publication_nodes where publication_id=? and version=1",UUID.class,first.id()));
      assertNotEquals(oldKey,db.queryForObject("select credential_id from image_publication_nodes where publication_id=? and version=2",UUID.class,first.id()));
      var legacy=context.getBean(ModelAdminController.class);
      legacy.configuration("TEST_GPT",new ModelAdminController.ConfigurationRequest(
          new ModelAdminController.ProviderRequest("TEST_VENDOR","Test","openai_images"),"GPT Image 2","gpt-image-2",true,true,
          new ModelAdminController.NodeRequest("primary","openai_images","https://one.invalid","key",30000,0),
          new ModelAdminController.NodeRequest("backup","openai_images","https://two.invalid","key2",30000,0)));
      var both=pub.list(ALL);
      assertEquals(2,both.items().size());
      assertEquals(2,both.items().stream().filter(ImagePublicationController.Entry::available).count());
      assertEquals(first.id(),both.defaultId());
      var other=both.items().stream().filter(i->!i.id().equals(first.id())).findFirst().orElseThrow();
      var stop=pub.change(first.id(),new PublicationStore.Change(UUID.randomUUID(),both.revision(),2,null,
          "disable",false,other.id(),null),"model-editor",EDIT);
      assertEquals(other.id(),stop.defaultId());
      assertEquals(1,pub.list(ALL).items().stream().filter(ImagePublicationController.Entry::enabled).count());
      assertEquals(2,count("image_publication_nodes where publication_id='"+first.id()+"'"));
    });
  }

  @Test void modeAspectAndReferencesFormOnlyReachablePricesAndTimedApprovalsSurviveReadback() throws Exception {
    var base=sample();
    ((ObjectNode)base.at("/config")).put("modelId","qwen-image-3.0-pro");
    ((ObjectNode)base.at("/config/modes/1/inputs/image")).put("max",1);
    var update=base.deepCopy().put("expectedVersion",1).put("requestId",UUID.randomUUID().toString());
    update.remove(List.of("primaryKey","config"));
    var tariff=update.putObject("pricing").put("promoStart","2026-12-31T10:00:00.001+08:00")
        .put("promoEnd","2027-01-01T10:00:00+08:00");
    tariff.putArray("dimensions").add("mode").add("resolution").add("ratio").add("references");
    var rows=tariff.putArray("rows");
    for (var mode:List.of("text","reference")) for (var tier:List.of("1K","2K")) for (var ratio:List.of("1:1","3:4"))
      rows.addObject().put("spec","mode="+mode+"|resolution="+tier+"|ratio="+ratio+
          "|references="+("text".equals(mode)?0:1)).put("unit","image").put("points",12).put("promo",9);
    var create=bytes(base);
    var payload=bytes(update);
    new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()))
        .executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var draft=api.create(ALL,"owner",create);
      api.price(PRICE,"price-only",draft.id(),payload);
      var pub=context.getBean(ImagePublicationController.class);
      assertTrue(pub.readiness(draft.id(),EDIT).approved());
      assertTrue(pub.readiness(draft.id(),EDIT).priceDifferences().isEmpty());
      assertEquals(8,api.get(ALL,draft.id()).pricing().rows().size());
    });
  }

  @Test void unchangedLegacyTariffRequiresSignoffButPricingRightsCannotPublishOrRevoke() throws Exception {
    var base=sample();
    ((ObjectNode)base.at("/config")).put("modelId","qwen-image-3.0-pro");
    ((ObjectNode)base.at("/config/modes/1/inputs/image")).put("max",1);
    ((com.fasterxml.jackson.databind.node.ArrayNode)base.at("/pricing/rows")).addObject()
        .put("unit","image").put("points",12).put("spec","resolution=2K");
    var create=bytes(base);
    base.remove(List.of("primaryKey","config"));
    var approval=bytes(base.put("expectedVersion",1).put("requestId",UUID.randomUUID().toString()));
    var pub=context.getBean(ImagePublicationController.class);
    new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()))
        .executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var id=api.create(ALL,"owner",create).id();
      db.update("update model_draft_versions set price_approved_by=null,price_scope_digest=null where draft_id=?",id);
      assertFalse(pub.readiness(id,PRICE).approved());
      assertFalse(pub.readiness(id,EDIT).missing().isEmpty());
      api.price(PRICE,"pricer",id,approval);
      var ready=pub.readiness(id,EDIT);
      assertTrue(ready.approved());
      var op=new PublicationStore.Change(UUID.randomUUID(),ready.revision(),0,2,"publish",false,null,null);
      assertEquals(403,assertThrows(ResponseStatusException.class,()->pub.publish(id,op,"pricer",PRICE)).getStatusCode().value());
      var receipt=pub.publish(id,op,"editor",EDIT);
      var revoke=new PublicationStore.Change(UUID.randomUUID(),receipt.revision(),1,null,"revoke",false,null,"primary");
      assertEquals(403,assertThrows(ResponseStatusException.class,
          ()->pub.change(receipt.id(),revoke,"pricer",PRICE)).getStatusCode().value());
      assertTrue(pub.list(EDIT).items().getFirst().available());
    });
  }

  @AfterAll void cleanup() {
    if (context!=null) context.close();
    if (root!=null) root.execute("drop schema if exists " + schema + " cascade");
  }

  private ObjectNode presetRequest(String action,String code,int revision) throws Exception {
    ObjectNode op=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("action",action)
        .put("expectedRevision",revision);
    if (code!=null) op.put("code",code);
    if (action.equals("create") || action.equals("version")) {
      var draft=sample().path("config");
      var p=op.putObject("parameters").put("name","拓展图像").put("provider","新厂商").put("template","I25");
      p.putObject("models").put("image","partner/image-"+(revision+1));
      p.set("fields",draft.get("fields"));
      p.set("modes",draft.get("modes"));
      ((ObjectNode)p.at("/modes/1/inputs/image")).put("max",1).put("fileMb",5).putArray("formats").add("PNG");
      p.putArray("dimensions").add("resolution");
    }
    return op;
  }

  @Test void newVendorSurvivesPublishingVersioningArchivalAndRestore() throws Exception {
    var request=presetRequest("create",null,0);
    ((ObjectNode)request.at("/parameters/models")).put("image","中文型号 2.1");
    byte[] create=bytes(request);
    var first=api.manage(EDIT,"editor",create);
    assertEquals(first,api.manage(EDIT,"editor",create));
    String code=first.code();
    var original=sample().put("presetCode",code);
    ((ObjectNode)original.get("config")).put("modelId","中文型号 2.1").put("name","独立厂商");
    ((ObjectNode)original.at("/config/modes/1/inputs/image")).put("max",1).put("fileMb",5);
    assertThrows(ResponseStatusException.class,()->api.create(ALL,"editor",bytes(original)));
    ((ObjectNode)original.at("/config/modes/1/inputs/image")).putArray("formats").add("PNG");
    ((com.fasterxml.jackson.databind.node.ArrayNode)original.at("/pricing/rows")).addObject()
        .put("unit","image").put("points",12).put("spec","resolution=2K");
    var draft=api.create(ALL,"editor",bytes(original));
    assertTrue(api.list(EDIT,"image","独立厂商","all",1,10).items().getFirst().publishable());
    var second=api.manage(EDIT,"editor",bytes(presetRequest("version",code,1)));
    assertEquals(2,second.version());
    assertEquals("partner/image-2",api.presets(EDIT).stream().filter(p->p.code().equals(code))
        .findFirst().orElseThrow().capability().model());
    assertEquals("中文型号 2.1",api.get(EDIT,draft.id()).preset().capability().model());
    original.put("requestId",UUID.randomUUID().toString());
    assertEquals(409,assertThrows(ResponseStatusException.class,()->api.create(ALL,"editor",bytes(original)))
        .getStatusCode().value());
    api.manage(EDIT,"editor",bytes(presetRequest("archive",code,2)));
    assertFalse(api.presets(EDIT).stream().anyMatch(p->p.code().equals(code)));
    var archivedDraft=api.list(EDIT,"image","独立厂商","all",1,10).items().getFirst();
    assertEquals(api.get(EDIT,draft.id()).preset().definition().modes().stream()
        .map(m->m.label()).toList(),archivedDraft.modeLabels());
    original.put("presetVersion",2);
    assertEquals(409,assertThrows(ResponseStatusException.class,()->api.create(ALL,"editor",bytes(original)))
        .getStatusCode().value());
    var pub=context.getBean(ImagePublicationController.class);
    new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()))
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var ready=pub.readiness(draft.id(),ALL);
          assertTrue(ready.missing().isEmpty(),ready.missing().toString());
          pub.publish(draft.id(),new PublicationStore.Change(UUID.randomUUID(),ready.revision(),0,1,
              "publish",false,null,null),"editor",EDIT);
          assertEquals(1,api.archived(EDIT).stream().filter(p->p.code().equals(code)).findFirst().orElseThrow().onSale());
          assertEquals("I25:中文型号 2.1",db.queryForObject(
              "select custom_template||':'||provider_model_id from image_publication_versions where draft_id=?",
              String.class,draft.id()));
        });
    api.manage(EDIT,"editor",bytes(presetRequest("restore",code,3)));
    assertTrue(api.presets(EDIT).stream().anyMatch(p->p.code().equals(code) && p.version()==2 && p.revision()==4));
    assertEquals(4,db.queryForObject("select count(*) from model_preset_audits where code=?",Integer.class,code));
  }

  @Test void presetAuthorityAndConcurrentVersions() throws Exception {
    String path="/api/admin/models/presets";
    var request=presetRequest("create",null,0);
    for (String role:List.of("read","price")) {
      mvc.perform(get(path+"/templates").header("Authorization","Bearer "+role)).andExpect(status().isOk());
      mvc.perform(post(path).header("Authorization","Bearer "+role).contentType("application/json")
          .content(bytes(request))).andExpect(status().isForbidden());
    }
    var malformed=request.deepCopy();
    ((ObjectNode)malformed.at("/parameters/modes/0/fields")).putNull("ratio");
    mvc.perform(post(path).header("Authorization","Bearer edit").contentType("application/json")
        .content(bytes(malformed))).andExpect(status().isBadRequest());
    for (String invalid:List.of("bad?secret","../route","/v1/images","A#B"," 前导","尾随 ","a\tb","混合\nID","a/./型号","x%2fy","a:/x","中文".repeat(65))) {
      var attempt=request.deepCopy();
      ((ObjectNode)attempt.at("/parameters/models")).put("image",invalid);
      mvc.perform(post(path).header("Authorization","Bearer edit").contentType("application/json")
          .content(bytes(attempt))).andExpect(status().isBadRequest());
    }
    mvc.perform(post(path).header("Authorization","Bearer edit").contentType("application/json")
        .content(bytes(request.deepCopy().put("primaryKey","fixture")))).andExpect(status().isBadRequest());
    var code=api.manage(EDIT,"editor",bytes(request)).code();
    try (var pool=Executors.newFixedThreadPool(2)) {
      CountDownLatch start=new CountDownLatch(1);
      List<Future<Integer>> results=new ArrayList<>();
      for (int i=0;i<2;i++) results.add(pool.submit(()->{
        start.await();
        try {return api.manage(EDIT,"editor",bytes(presetRequest("version",code,1))).version();}
        catch (ResponseStatusException e) {return e.getStatusCode().value();}
      }));
      start.countDown();
      assertEquals(Set.of(2,409),Set.of(results.getFirst().get(10,TimeUnit.SECONDS),results.getLast().get(10,TimeUnit.SECONDS)));
    }
  }

  private ObjectNode sample() throws Exception {
    var request = (ObjectNode) json.readTree("""
        {"presetCode":"I25","presetVersion":1,"expectedVersion":0,"primaryKey":"test-only-value",
         "config":{"name":"Qwen Pro","englishName":"","description":"","englishDescription":"",
            "sortOrder":0,"preferred":false,"provider":"fixture","protocol":"bailian_images","modelId":"example",
            "primary":{"url":"https://example.invalid/v1","timeoutMs":30000,"maxRetries":1},
            "fields":{"ratio":["1:1","3:4"],"count":["1","2"],"resolution":["1K","2K"]},
            "modes":[{"id":"text","fields":{},"inputs":{}},{"id":"reference","fields":{},
              "inputs":{"image":{"min":1,"max":3,"formats":[]}}}]},
         "pricing":{"dimensions":["resolution"],"rows":[{"spec":"resolution=1K","points":37,"unit":"image"}]}}
        """);
    return request.put("requestId",UUID.randomUUID().toString());
  }

  private byte[] bytes(ObjectNode request) throws Exception { return json.writeValueAsBytes(request); }
  private long count(String table) { return db.queryForObject("select count(*) from "+table,Long.class); }
  private ObjectNode preview(ObjectNode original) throws Exception {
    var r = original.deepCopy();
    r.remove(List.of("requestId","primaryKey"));
    r.put("newPrimary",true).put("newBackup",false);
    r.set("selection",json.readTree("""
        {"mode":"reference","values":{"ratio":"1:1","count":"2","resolution":"1K"},"inputs":{"image":2}}
        """));
    return r;
  }

  @Test void selectionIsCheckedAndMissingPricesNeverUseGlobalRate() throws Exception {
    var r = preview(sample());
    var first = api.preview(ALL,bytes(r));
    assertEquals(1,first.missingPrices());
    assertEquals(74,first.quote().total());
    ((ObjectNode)r.at("/selection/values")).put("resolution","2K");
    var absent = api.preview(ALL,bytes(r));
    assertNull(absent.quote());
    assertEquals("resolution=2K",absent.selectedSpec());
    ((ObjectNode)r.at("/selection/inputs")).put("image",4);
    assertThrows(ResponseStatusException.class,()->api.preview(ALL,bytes(r)));
    ((ObjectNode)r.at("/selection/inputs")).put("image",2);
    ((ObjectNode)r.at("/selection/values")).put("resolution","4K");
    assertThrows(ResponseStatusException.class,()->api.preview(ALL,bytes(r)));
  }

  @Test void idempotentSaveHasOneAuditNoSideEffectsAndNoRecoverableKeyInResponses() throws Exception {
    long before = count("model_draft_versions");
    var live = db.queryForList("select * from models order by id");
    byte[] input = bytes(sample());
    Saved saved = api.create(ALL,"operator",input);
    assertEquals(saved,api.create(ALL,"operator",input));
    ObjectNode changed = (ObjectNode) json.readTree(input);
    ((ObjectNode)changed.at("/pricing/rows/0")).put("points",39);
    assertEquals(409,assertThrows(ResponseStatusException.class,()->api.create(ALL,"operator",bytes(changed)))
        .getStatusCode().value());
    assertEquals(before+1,count("model_draft_versions"));
    assertEquals(live,db.queryForList("select * from models order by id"));
    assertEquals(0,count("generation_tasks")+count("credit_transactions")+count("model_endpoints"));
    String envelope = db.queryForObject("select encrypted_secret from model_draft_credentials where draft_id=?",
        String.class,saved.id());
    assertEquals("test-only-value",new CredentialCipher(KEY).decrypt(envelope));
    assertTrue(api.get(ALL,saved.id()).keys().primary());
    String publicJson = json.writeValueAsString(List.of(api.get(ALL,saved.id()),api.history(ALL,1,50),
        api.list(ALL,"image","","all",1,50)));
    assertFalse(publicJson.contains("test-only-value") || publicJson.contains(envelope));
    assertEquals(0,db.queryForObject("select count(*) from model_draft_versions where configuration::text like '%test-only-value%'",Integer.class));
    assertTrue((int)context.getBean(ModelAdminController.class).reencryptCredentials("test").get("updatedCount")>=1);
    assertNotEquals(envelope,db.queryForObject("select encrypted_secret from model_draft_credentials where draft_id=?",
        String.class,saved.id()));
  }

  @Test void separatePermissionsAndStrictJsonOnHttpBoundary() throws Exception {
    var input = sample();
    var saved = api.create(ALL,"operator",bytes(input));
    UUID id = saved.id();
    mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
    mvc.perform(post(ROOT).header("Authorization","Bearer edit").contentType("application/json")
        .content(bytes(input))).andExpect(status().isForbidden());
    mvc.perform(post(ROOT).header("Authorization","Bearer read").contentType("application/json")
        .content(bytes(input))).andExpect(status().isForbidden());
    String detail = mvc.perform(get(ROOT+"/"+id).header("Authorization","Bearer edit"))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    assertTrue(json.readTree(detail).path("pricing").isNull());
    assertFalse(detail.contains("test-only-value"));
    var preview = preview(input);
    preview.put("id",id.toString()).put("expectedVersion",1).put("newPrimary",false);
    preview.remove(List.of("pricing","config"));
    var hidden = mvc.perform(post(ROOT+"/preview").header("Authorization","Bearer read")
        .contentType("application/json").content(bytes(preview))).andExpect(status().isOk()).andReturn();
    assertTrue(json.readTree(hidden.getResponse().getContentAsByteArray()).path("quote").isNull());

    input.put("expectedVersion",1).put("requestId",UUID.randomUUID().toString());
    mvc.perform(put(ROOT+"/"+id+"/pricing").header("Authorization","Bearer price")
        .contentType("application/json").content(bytes(input))).andExpect(status().isForbidden());
    input.remove(List.of("config","primaryKey"));
    ((ObjectNode)input.at("/pricing/rows/0")).put("points",52);
    mvc.perform(put(ROOT+"/"+id+"/pricing").header("Authorization","Bearer price")
        .contentType("application/json").content(bytes(input))).andExpect(status().isOk());
    assertEquals(52,api.get(PRICE,id).pricing().rows().getFirst().points());
    assertEquals(List.of("独立定价：调整 1 项"),api.history(PRICE,1,1).items().getFirst().changes());
    assertEquals(List.of("配置更新"),api.history(EDIT,1,1).items().getFirst().changes());

    for (String malformed : List.of("0","-1","1000001","1.5","\"12\"","true","null")) {
      String invalid = sample().toString().replace("\"points\":37","\"points\":"+malformed);
      var response = mvc.perform(post(ROOT).header("Authorization","Bearer all")
          .contentType("application/json").content(invalid)).andExpect(status().isBadRequest()).andReturn();
      assertFalse(response.getResponse().getContentAsString().contains("test-only-value"));
      assertEquals("MODEL_CONFIGURATION_ERROR",json.readTree(response.getResponse().getContentAsByteArray()).path("code").asText());
    }
    var modelOnly = sample();
    modelOnly.remove("pricing");
    modelOnly.put("expectedVersion",2);
    ((ObjectNode)modelOnly.at("/config/modes/1/inputs/image")).put("max",2);
    assertEquals(403,assertThrows(ResponseStatusException.class,()->api.update(EDIT,"edit",id,bytes(modelOnly)))
        .getStatusCode().value());
    assertEquals(2,api.get(EDIT,id).version());
  }

  @Test void clipAndSecondQuotesRespectPromotionBoundariesAndMaterialLimits() {
    var preset = api.presets(ALL).stream().filter(p->p.code().equals("V02")).findFirst().orElseThrow();
    var input = new Input(0,1,null,List.of(),null);
    var mixed = new Choice("mixed",Map.of("duration",List.of("10"),"ratio",List.of("1:1")),
        Map.of("image",input,"audio",input,"video",input),1,null);
    var cfg = new Config("Video","","","",0,false,"","ark_video","",
        new Node("",30000,1),null,Map.of("count",List.of("2"),"resolution",List.of("720p")),List.of(mixed));
    DraftRules.validate(preset,cfg,new Keys(false,false));
    var start = OffsetDateTime.parse("2026-12-31T08:00:00+08:00");
    var end = start.plusHours(3);
    var prices = new Pricing(List.of("audio","source"),List.of(
        new Price("audio=0|source=0","clip",60,40),
        new Price("audio=1|source=0","second",9,8)),start,end);
    var matrix = DraftPricing.validate(preset,cfg,prices);
    assertEquals(3,matrix.specs().size());
    assertFalse(matrix.specs().contains("audio=1|source=1"));
    var values = Map.of("count","2","duration","10","resolution","720p","ratio","1:1");
    var clip = new Selection("mixed",values,Map.of());
    var audio = new Selection("mixed",values,Map.of("audio",1));
    assertEquals(120,DraftPricing.estimate(cfg,prices,matrix,clip,start.toInstant().minusMillis(1)).quote().total());
    assertEquals(80,DraftPricing.estimate(cfg,prices,matrix,clip,start.toInstant()).quote().total());
    assertEquals(160,DraftPricing.estimate(cfg,prices,matrix,audio,end.toInstant().minusMillis(1)).quote().total());
    assertEquals(180,DraftPricing.estimate(cfg,prices,matrix,audio,end.toInstant()).quote().total());
    var invalid = new Selection("mixed",values,Map.of("audio",1,"video",1));
    assertThrows(ResponseStatusException.class,()->DraftPricing.estimate(cfg,prices,matrix,invalid,start.toInstant()));
  }

  @Test void sameNameAndIncompleteProtocolNeverReuseAnotherDraftOrSecret() throws Exception {
    var a=sample();
    var first=api.create(ALL,"one",bytes(a));
    var b=sample();
    var config=(ObjectNode)b.get("config");
    config.put("protocol","unlisted");
    assertEquals(400,assertThrows(ResponseStatusException.class,()->api.create(ALL,"one",bytes(b))).getStatusCode().value());
    config.put("protocol","");
    assertEquals(400,assertThrows(ResponseStatusException.class,()->api.create(ALL,"one",bytes(b))).getStatusCode().value());
    b.remove("primaryKey");
    var second=api.create(ALL,"one",bytes(b));
    assertNotEquals(first.id(),second.id());
    assertTrue(api.get(ALL,first.id()).keys().primary());
    assertFalse(api.get(ALL,second.id()).keys().primary());
    assertTrue(api.list(ALL,"image","Qwen Pro","incomplete",1,50).items().stream()
        .anyMatch(d->d.id().equals(second.id()) && d.missing().contains("接入协议")));
  }

  @Test void endpointIdentityIsBoundAndSimultaneousEditsCannotClobberEachOther() throws Exception {
    var seed = sample();
    var saved = api.create(ALL,"one",bytes(seed));
    seed.remove("primaryKey");
    seed.put("expectedVersion",1).put("requestId",UUID.randomUUID().toString());
    var node = (ObjectNode)seed.at("/config/primary");
    for (String url : List.of("https://changed.invalid","https://name@example.invalid",
        "https://example.invalid/?key=123","https://example.invalid/#key")) {
      node.put("url",url);
      assertEquals(400,assertThrows(ResponseStatusException.class,()->api.update(ALL,"two",saved.id(),bytes(seed)))
          .getStatusCode().value());
    }
    node.put("url","https://EXAMPLE.invalid:443");
    var first = seed.deepCopy();
    ((ObjectNode)first.at("/config")).put("name","A");
    var second = seed.deepCopy().put("requestId",UUID.randomUUID().toString());
    ((ObjectNode)second.at("/config")).put("name","B");
    try (var pool = Executors.newFixedThreadPool(2)) {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<Integer>> results = new ArrayList<>();
      for (var input : List.of(first,second)) results.add(pool.submit(()->{
        start.await();
        try { return api.update(ALL,"two",saved.id(),bytes(input)).version(); }
        catch (ResponseStatusException e) { return e.getStatusCode().value(); }
      }));
      start.countDown();
      assertEquals(Set.of(2,409),Set.of(results.getFirst().get(10,TimeUnit.SECONDS),results.getLast().get(10,TimeUnit.SECONDS)));
    }
    assertTrue(api.get(ALL,saved.id()).keys().primary());
    assertEquals(2,db.queryForObject("select count(*) from model_draft_versions where draft_id=?",Integer.class,saved.id()));
  }
}
