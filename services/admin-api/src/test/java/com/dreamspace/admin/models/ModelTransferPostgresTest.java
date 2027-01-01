package com.dreamspace.admin.models;

import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ModelTransferPostgresTest {
  private static final Set<String> ALL = Set.of("models.read","models.write","system_settings.read","system_settings.write");
  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
  private static final String ROOT = "/api/admin/models/transfer/";
  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
  private final String schema = "ds_transfer_" + UUID.randomUUID().toString().replace("-","");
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
    var required=new HashSet<>(ALL);
    required.add("models.transfer");
    for(String absent:required) {
      var grants=new HashSet<>(required);
      grants.remove(absent);
      when(auth.require(absent)).thenReturn(new AdminAuthService.Session("operator",
          Instant.now().plusSeconds(1800),grants.toArray(String[]::new)));
    }
    var controller=new ModelTransferController(transfer(KEY),new TransferWorkbook(json),json);
    mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(
        new com.dreamspace.admin.auth.AdminAuthErrorHandler(), new ModelTransferController.Errors())
        .addFilters(new AdminAuthFilter(auth,db)).build();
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
  private ModelTransferService transfer(String key) {
    var store=new DraftStore(db,json);
    return new ModelTransferService(db,json,store,new AiTagModelAdminController(db,key,""),
        new VideoPublicationController(db,json,store,key,""),new ModelAdminController(db,key),
        new com.dreamspace.admin.settings.PricingSettingsService(db,json),key,"");
  }

  @Test void transferRequiresAllFiveGrantsBeforeProcessingTheFile() throws Exception {
    var before=count("model_transfer_audits");
    var previews=count("model_transfer_previews");
    for(String action:List.of("export","preview","import")) {
      mvc.perform(post(ROOT+action).contentType("application/json").content("{}"))
          .andExpect(status().isUnauthorized());
      for(String absent:List.of("models.transfer","models.read","models.write","system_settings.read","system_settings.write")) {
        mvc.perform(post(ROOT+action).header("Authorization","Bearer "+absent)
            .contentType("application/json").content("{}")).andExpect(status().isForbidden());
      }
    }
    assertEquals(before,count("model_transfer_audits"));
    assertEquals(previews,count("model_transfer_previews"));
  }

  @Test void encryptedTransferSeparatesLiveAndDraftRekeysAndRollsBackOnFailure() throws Exception {
    var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
    var source=transfer(KEY);
    byte[] otherKey=new byte[32];Arrays.fill(otherKey,(byte)7);
    var target=transfer(Base64.getEncoder().encodeToString(otherKey));
    var workbook=new TransferWorkbook(json);
    String password="isolated workbook",actor="transfer-test",hash="c".repeat(64);
    var pub=context.getBean(ImagePublicationController.class);
    var original=sample();
    ((ObjectNode)original.get("config")).put("modelId","qwen-image-3.0-pro").put("name","新厂商 · 图片");
    ((ObjectNode)original.at("/config/modes/1/inputs/image")).put("max",1);
    ((ObjectNode)original.get("config")).putObject("backup").put("url","https://spare.invalid")
        .put("timeoutMs",40000).put("maxRetries",0);
    original.put("backupKey","synthetic-backup");
    ((com.fasterxml.jackson.databind.node.ArrayNode)original.at("/pricing/rows")).addObject()
        .put("unit","image").put("points",21).put("spec","resolution=2K");
    var modified=original.deepCopy().put("expectedVersion",1).put("requestId",UUID.randomUUID().toString())
        .put("primaryKey","synthetic-draft");
    ((ObjectNode)modified.at("/pricing/rows/1")).put("points",29);
    var payload=bytes(original);
    var update=bytes(modified);
    var custom=bytes(presetRequest("create",null,0));
    var file=tx.execute(status->{
      status.setRollbackOnly();
      api.manage(ALL,actor,custom);
      var draft=api.create(ALL,actor,payload);
      var ready=pub.readiness(draft.id(),ALL);
      pub.publish(draft.id(),new PublicationStore.Change(UUID.randomUUID(),ready.revision(),0,1,
          "publish",true,null,null),actor,ALL);
      api.update(ALL,actor,draft.id(),update);
      return workbook.write(source.snapshot(),password);
    });
    var incoming=workbook.read(file,password);
    var check=tx.execute(st->target.preview(incoming,hash,actor));
    assertNotNull(check.previewId(),()->check.lines().toString());
    assertTrue(check.counts().pending()>0);
    assertTrue(check.counts().presets()>0);
    var id=UUID.randomUUID();
    assertThrows(ResponseStatusException.class,()->tx.execute(st->target.apply(incoming,hash,"other",id,check.previewId())));
    assertThrows(ResponseStatusException.class,()->tx.execute(st->target.apply(incoming,"e".repeat(64),actor,id,check.previewId())));
    assertThrows(ResponseStatusException.class,()->tx.execute(st->{
      db.update("update image_catalog set revision=revision+1");
      return target.apply(incoming,hash,actor,id,check.previewId());
    }));
    var draftsBefore=count("model_drafts");
    var presetsBefore=count("model_presets");
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->tx.execute(st->{
      db.execute("alter table model_transfer_audits add constraint fail_import check(operation <> 'import') not valid");
      return target.apply(incoming,hash,actor,id,check.previewId());
    }));
    assertEquals(draftsBefore,count("model_drafts"));
    assertEquals(presetsBefore,count("model_presets"));
    tx.executeWithoutResult(st->{
      st.setRollbackOnly();
      var first=target.apply(incoming,hash,actor,id,check.previewId());
      assertEquals(check.counts(),first);
      assertEquals(first,target.apply(incoming,hash,actor,id,check.previewId()));
      assertEquals(0,target.preview(incoming,hash,actor).counts().added());
      var reexport=target.snapshot();
      assertTrue(incoming.equals(reexport),"All current rows must survive, including unpublished pricing");
      assertEquals(1,db.queryForObject("select count(*) from model_transfer_audits where actor=?",Integer.class,actor));
      assertFalse(db.queryForObject("select summary::text from model_transfer_audits where actor=?",String.class,actor)
          .contains("synthetic"));
      var dir=pub.list(ALL);
      var entry=dir.items().stream().filter(e->e.id().equals(dir.defaultId())).findFirst().orElseThrow();
      var remove=new PublicationStore.Change(UUID.randomUUID(),dir.revision(),entry.version(),null,"archive",false,null,null);
      assertThrows(ResponseStatusException.class,()->pub.change(entry.id(),remove,actor,ALL));
    });
  }
}
