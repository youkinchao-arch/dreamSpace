package com.dreamspace.admin.settings;

import com.dreamspace.admin.auth.AdminAuthErrorHandler;
import com.dreamspace.admin.auth.AdminAuthFilter;
import com.dreamspace.admin.auth.AdminAuthService;
import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WechatLoginSettingsTest {
  private static final String PATH = "/api/admin/system-settings/wechat-login";
  private static final String ORIGIN = "https://dream.example.test";
  private static final String WEBSITE = "wx1111111111111111";
  private static final String SERVICE = "wx2222222222222222";
  private static final String WEB_VALUE = "website-credential-test-only";
  private static final String SERVICE_VALUE = "service-credential-test-only";
  private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
  private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

  private ObjectNode input(long version, boolean enabled) {
    return json.createObjectNode().put("version",version).put("enabled",enabled)
        .put("websiteAppId",WEBSITE).put("serviceAppId",SERVICE);
  }

  @Test void requiresSettingsPermissionAndActualEmployeeNumber() throws Exception {
    var controller=mock(WechatLoginSettingsController.class);
    var auth=mock(AdminAuthService.class);
    for (String role : List.of("operations.read","system_settings.read","system_settings.write"))
      when(auth.require(role)).thenReturn(new AdminAuthService.Session("staff",Instant.now().plusSeconds(60),new String[]{role}));
    var http=MockMvcBuilders.standaloneSetup(controller).addFilters(new AdminAuthFilter(auth)).build();
    http.perform(get(PATH)).andExpect(status().isUnauthorized());
    http.perform(get(PATH).header("Authorization","Bearer operations.read")).andExpect(status().isForbidden());
    http.perform(put(PATH).header("Authorization","Bearer system_settings.read")
        .contentType("application/json").content("{}")).andExpect(status().isForbidden());
    verifyNoInteractions(controller);
    http.perform(get(PATH).header("Authorization","Bearer system_settings.read")).andExpect(status().isOk());
    var body=input(1,false);
    http.perform(put(PATH).header("Authorization","Bearer system_settings.write")
        .contentType("application/json").content(body.toString())).andExpect(status().isOk());
    verify(controller).get();
    verify(controller).save(json.readTree(body.toString()),"staff");
  }

  @Test void invalidShapeAndMissingOriginNeverEchoCredentials() throws Exception {
    var jdbc=mock(JdbcTemplate.class);
    var http=MockMvcBuilders.standaloneSetup(new WechatLoginSettingsController(jdbc,KEY,"",""))
        .setControllerAdvice(new AdminAuthErrorHandler(),new WechatLoginSettingsController.Errors()).build();
    for (var invalid : List.of(input(1,true),input(1,false).put("enabled","true"),
        input(1,false).put("version",0.5),input(1,false).put("version","2"),input(0,false))) {
      String body=http.perform(put(PATH).requestAttr("dreamspace.admin.employeeNo","test")
          .contentType("application/json").content(invalid.put("serviceSecret",SERVICE_VALUE).toString()))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYSTEM_SETTINGS_ERROR"))
          .andReturn().getResponse().getContentAsString();
      assertFalse(body.contains(SERVICE_VALUE));
    }
    verifyNoInteractions(jdbc);
  }

  private JdbcTemplate jdbc;
  private TransactionTemplate tx;
  private WechatLoginSettingsController api;

  private void exercise(Runnable tests) throws Exception {
    String url=System.getenv("DS_TEST_DATABASE_URL");
    assertNotNull(url,"This suite requires an explicit disposable database URL");
    String user=System.getenv("DS_TEST_DATABASE_USER"),password=System.getenv("DS_TEST_DATABASE_PASSWORD");
    var root=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
    String schema="ds_wechat_settings_"+UUID.randomUUID().toString().replace("-","");
    root.execute("create schema "+schema);
    try {
      var ds=new DriverManagerDataSource(url+(url.contains("?")?"&":"?")+"currentSchema="+schema,user,password);
      jdbc=new JdbcTemplate(ds);
      tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
      Path path=Path.of("").toAbsolutePath();
      while(!Files.isDirectory(path.resolve("database/migrations"))) path=path.getParent();
      // V54 indexes the original identity table. Settings have no payment dependency.
      Path migrations = path.resolve("database/migrations");
      jdbc.execute(Files.readString(migrations.resolve("V1__identity_entitlements_generation_models.sql"))
          .replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));
      jdbc.execute(Files.readString(migrations.resolve("V54__wechat_login.sql")));
      api=new WechatLoginSettingsController(jdbc,KEY,"",ORIGIN);
      tests.run();
    } finally {
      if(schema.matches("ds_wechat_settings_[0-9a-f]{32}")) root.execute("drop schema "+schema+" cascade");
    }
  }

  private WechatLoginSettingsController.View save(ObjectNode request) {
    return tx.execute(s->api.save(request,"editor").getBody());
  }
  private String query(String sql) { return jdbc.queryForObject(sql,String.class); }
  private void invalid(ObjectNode request,int status) {
    assertEquals(status,assertThrows(ResponseStatusException.class,()->save(request)).getStatusCode().value());
  }

  @Test @EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
  void defaultsAndIndependentCredentialsAreWriteOnlyAndAudited() throws Exception {
    exercise(()->{
      var first=api.get();
      assertFalse(first.getBody().enabled());
      assertEquals("private, no-store",first.getHeaders().getCacheControl());
      assertEquals(ORIGIN+"/api/user/auth/wechat/callback",first.getBody().callbackUrl());
      var website=save(input(1,true).put("serviceAppId","").put("websiteSecret",WEB_VALUE));
      assertTrue(website.enabled() && website.websiteSecretConfigured() && !website.serviceSecretConfigured());
      var both=save(input(2,true).put("serviceSecret",SERVICE_VALUE));
      assertEquals("editor",both.updatedBy());
      assertEquals(3,both.version());
      assertTrue(both.serviceSecretConfigured());
      assertEquals(both,save(input(3,true)));
      var cipher=new CredentialCipher(KEY);
      String web=query("select website_secret_encrypted from system_wechat_login_settings");
      String service=query("select service_secret_encrypted from system_wechat_login_settings");
      assertEquals(WEB_VALUE,cipher.decrypt(web));
      assertEquals(SERVICE_VALUE,cipher.decrypt(service));
      String audit=query("select json_agg(a)::text from wechat_login_setting_audits a");
      for(String raw:List.of(WEB_VALUE,SERVICE_VALUE,web,service)){
        assertFalse(audit.contains(raw));
        assertFalse(json.valueToTree(both).toString().contains(raw));
      }
      assertEquals("2",query("select count(*)::text from wechat_login_setting_audits"));
      assertEquals("1",query("select count(*)::text from wechat_login_setting_audits where service_changed and not website_changed and changed_by='editor'"));
      invalid(input(2,false),409);
      invalid(input(3,true).put("websiteAppId","wx3333333333333333"),400);
      api=new WechatLoginSettingsController(jdbc,"","","");
      assertFalse(save(input(3,false)).enabled());
      assertEquals(web,query("select website_secret_encrypted from system_wechat_login_settings"));
      assertEquals(service,query("select service_secret_encrypted from system_wechat_login_settings"));
      api=new WechatLoginSettingsController(jdbc,"","",ORIGIN);
      invalid(input(4,true),503);
    });
  }

  @Test @EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
  void malformedRequestsAndAuditOutageNeverChangeSettings() throws Exception {
    exercise(()->{
      var first=api.get().getBody();
      var valid=input(1,true).put("websiteSecret",WEB_VALUE).put("serviceSecret",SERVICE_VALUE);
      invalid(input(1,true),400);
      invalid(input(1,true).put("websiteAppId","").put("serviceAppId",""),400);
      invalid(valid.deepCopy().put("serviceAppId",WEBSITE),400);
      invalid(valid.deepCopy().put("websiteAppId","invalid"),400);
      invalid(valid.deepCopy().put("websiteSecret","bad"),400);
      invalid(valid.deepCopy().put("serviceSecret"," ").put("serviceAppId",""),400);
      invalid(valid.deepCopy().put("websiteSecret",false),400);
      invalid(valid.deepCopy().putNull("serviceAppId"),400);
      jdbc.execute("alter table wechat_login_setting_audits add constraint simulate_outage check(revision=1)");
      assertThrows(DataIntegrityViolationException.class,()->save(valid));
      assertEquals(first,api.get().getBody());
      assertEquals("0",query("select count(*)::text from wechat_login_setting_audits"));
    });
  }
}
