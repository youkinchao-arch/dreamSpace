package com.dreamspace.admin.settings;

import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST",matches="true")
class PaymentSettingsPostgresTest {
 JdbcTemplate root,jdbc;String schema;TransactionTemplate tx;PaymentSettingsAdminController controller;ObjectMapper json=new ObjectMapper();MockHttpServletRequest http=new MockHttpServletRequest();
 final String key=Base64.getEncoder().encodeToString(new byte[32]);
 @BeforeEach void setup()throws Exception{
  String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev"),user=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing"),password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");root=new JdbcTemplate(new DriverManagerDataSource(url,user,password));schema="ds_payment_settings_test_"+UUID.randomUUID().toString().replace("-","");root.execute("create schema "+schema);var ds=new DriverManagerDataSource(url+"?currentSchema="+schema,user,password);jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));Path path=Path.of(System.getProperty("ds.projectRoot",".")).toAbsolutePath();while(!Files.isDirectory(path.resolve("database/migrations")))path=path.getParent();
  try(var files=Files.list(path.resolve("database/migrations"))){for(var f:files.filter(p->p.toString().endsWith(".sql")).sorted(Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())jdbc.execute(Files.readString(f).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));}
  controller=new PaymentSettingsAdminController(jdbc,key,"");http.setAttribute("dreamspace.admin.employeeNo","test-admin");
 }
 @AfterEach void cleanup(){if(schema!=null&&schema.matches("ds_payment_settings_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade");}
 PaymentSettingsAdminController.Request request(Map<String,Map<String,Object>> configs,List<Map<String,Object>> methods,long version){return json.convertValue(Map.of("enabled",false,"provider","stripe","currency","CNY","merchantRegion","CN","gatewayConfigs",configs,"paymentMethods",methods,"version",version),PaymentSettingsAdminController.Request.class);}
 PaymentSettingsAdminController.Response save(Map<String,Map<String,Object>> configs,List<Map<String,Object>> methods,long version){return tx.execute(s->controller.save(request(configs,methods,version),http));}
 @Test void allSecretNamesAreEncryptedRedactedAndBlankOrMaskedValuesPreserveThem()throws Exception{
  var fields=new LinkedHashMap<String,Object>(Map.of("apiKey","sk_live_sensitive","webhookSecret","whsec_sensitive","sandboxApiKey","sk_test_sensitive","sandboxWebhookSecret","whsec_test_sensitive"));
  var first=save(Map.of("stripe",fields),List.of(),0);String raw=jdbc.queryForObject("select gateway_configs::text from system_payment_settings where id=1",String.class);assertFalse(raw.contains("sensitive"));assertFalse(json.writeValueAsString(first).contains("v1:"));assertFalse(json.writeValueAsString(first).contains("sensitive"));
  for(String field:fields.keySet())assertEquals(Map.of("configured",true),first.gatewayConfigs().get("stripe").get(field));
  var second=save(Map.of("stripe",new LinkedHashMap<>(Map.of("apiKey","","webhookSecret",Map.of("configured",true)))),List.of(),1);assertEquals(2,second.version());assertEquals(raw,jdbc.queryForObject("select gateway_configs::text from system_payment_settings where id=1",String.class));
  assertEquals(409,assertThrows(ResponseStatusException.class,()->save(Map.of(),List.of(),0)).getStatusCode().value());assertEquals("test-admin",second.updatedBy());
 }
 @Test void unknownNestedFieldsDuplicateMethodsAndWrongUrlsCannotBeSaved(){
  var invalid=List.of(Map.of("unknown","value"),Map.of("apiKey",Map.of("nestedSecret","sensitive")),Map.of("products",List.of(Map.of("planCode","a","unexpected","secret"))));
  for(var fields:invalid){Map<String,Object> copy=new LinkedHashMap<>();fields.forEach(copy::put);assertThrows(ResponseStatusException.class,()->save(Map.of("stripe",copy),List.of(),0));}
  var m=Map.<String,Object>of("provider","stripe","name","卡","type","card");assertThrows(ResponseStatusException.class,()->save(Map.of(),List.of(m,m),0));assertThrows(ResponseStatusException.class,()->save(Map.of("epay",Map.of("endpoint","http://public.example")),List.of(),0));assertEquals(0,controller.get().version());
 }
 @Test void legacyStripeSecretsSurviveFirstStructuredSave(){
  String encrypted=new CredentialCipher(key).encrypt("sk_test_legacy");jdbc.update("update system_payment_settings set stripe_encrypted_secret=?,stripe_encrypted_webhook_secret=?,test_mode=true",encrypted,new CredentialCipher(key).encrypt("whsec_legacy"));assertEquals(Map.of("configured",true),controller.get().gatewayConfigs().get("stripe").get("sandboxApiKey"));
  save(Map.of("stripe",Map.of("enabled",false,"testMode",true,"sandboxApiKey","")),List.of(),0);
  String stored=jdbc.queryForObject("select gateway_configs->'stripe'->>'sandboxApiKey' from system_payment_settings where id=1",String.class);assertEquals(encrypted,stored);
 }
 @Test void paypalSecretsAreEncryptedEnvironmentIsolatedAndAllSixTabsCanBeSaved(){
  var config=Map.<String,Object>of("enabled",true,"testMode",true,"clientId","live-id","clientSecret","live-sensitive","webhookId","live-hook","merchantId","live-merchant","sandboxClientId","test-id","sandboxClientSecret","test-sensitive","sandboxWebhookId","test-hook","sandboxMerchantId","test-merchant");
  var configs=new LinkedHashMap<String,Map<String,Object>>();for(String gateway:List.of("epay","stripe","creem","waffo_pancake","waffo"))configs.put(gateway,Map.of("enabled",false));configs.put("paypal",config);
  var first=save(configs,List.of(Map.of("name","PayPal","provider","paypal","type","paypal")),0);
  var read=first.gatewayConfigs().get("paypal");assertEquals(Map.of("configured",true),read.get("clientSecret"));assertEquals(Map.of("configured",true),read.get("sandboxClientSecret"));assertEquals("test-id",read.get("sandboxClientId"));
  String stored=jdbc.queryForObject("select gateway_configs::text from system_payment_settings where id=1",String.class);assertFalse(stored.contains("sensitive"));
  save(Map.of("paypal",Map.of("clientSecret","","sandboxClientSecret","")),first.paymentMethods(),1);assertEquals(stored,jdbc.queryForObject("select gateway_configs::text from system_payment_settings where id=1",String.class));
  assertThrows(ResponseStatusException.class,()->save(Map.of(),List.of(Map.of("name","bad","provider","paypal","type","card")),2));
 }
}
