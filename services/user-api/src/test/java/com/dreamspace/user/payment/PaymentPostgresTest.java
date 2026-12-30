package com.dreamspace.user.payment;

import com.dreamspace.shared.security.CredentialCipher;
import java.nio.file.*;
import java.security.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="DS_POSTGRES_TEST", matches="true")
class PaymentPostgresTest {
  JdbcTemplate jdbc,root;String schema;UUID user,other,plan;String code;PaymentService service;
  final CredentialCipher cipher=new CredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
  static String privateKey,publicKey;AtomicInteger calls=new AtomicInteger();String provider="stripe";boolean failTransport,failCheckout,crashCheckout;
  @BeforeAll static void keys()throws Exception{var pair=KeyPairGenerator.getInstance("RSA");pair.initialize(2048);var keys=pair.generateKeyPair();privateKey=Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());publicKey=Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());}
  @BeforeEach void setup()throws Exception{
    String url=System.getenv().getOrDefault("DS_TEST_DATABASE_URL","jdbc:postgresql://127.0.0.1:5432/dreamspace_dev"),username=System.getenv().getOrDefault("DS_TEST_DATABASE_USER","wing"),password=System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD","");
    root=new JdbcTemplate(new DriverManagerDataSource(url,username,password));schema="ds_payment_test_"+UUID.randomUUID().toString().replace("-","");root.execute("create schema "+schema);
    var source=new DriverManagerDataSource(url+"?currentSchema="+schema,username,password);jdbc=new JdbcTemplate(source);Path path=Path.of(System.getProperty("ds.projectRoot",".")).toAbsolutePath();while(!Files.isDirectory(path.resolve("database/migrations")))path=path.getParent();
    try(var files=Files.list(path.resolve("database/migrations"))){for(Path f:files.filter(p->p.toString().endsWith(".sql")).sorted(Comparator.comparingInt(p->Integer.parseInt(p.getFileName().toString().split("__")[0].substring(1)))).toList())jdbc.execute(Files.readString(f).replace("CREATE EXTENSION IF NOT EXISTS pgcrypto;",""));}
    user=user("payer");other=user("other");UUID p=jdbc.queryForObject("insert into plans(code,name) values('test_10','测试充值') returning id",UUID.class);code="test_10";plan=jdbc.queryForObject("insert into plan_versions(plan_id,version,price_cents,grant_points,status) values(?,1,1000,500,'published') returning id",UUID.class,p);
    service=new PaymentService(jdbc,new DataSourceTransactionManager(source),cipher,"https://app.test/#recharge/success","https://app.test/#recharge/cancel",new PaymentGateways(this::send));
    configure("stripe");
  }
  @AfterEach void cleanup(){if(schema!=null&&schema.matches("ds_payment_test_[0-9a-f]{32}"))root.execute("drop schema "+schema+" cascade");}
  UUID user(String label){UUID id=UUID.randomUUID();jdbc.update("insert into users(id,email,password_hash,nickname) values(?,?,'test',?)",id,label+"@test.invalid",label);jdbc.update("insert into credit_accounts(user_id) values(?)",id);return id;}
  void configure(String gateway){provider=gateway;var c=new LinkedHashMap<String,Object>();c.put("enabled",true);c.put("testMode",true);c.put("merchantId","merchant");c.put("endpoint","https://epay.test");c.put("notifyUrl","https://api.test/api/user/payments/webhooks/"+gateway);c.put("signType","MD5");c.put("md5Key",cipher.encrypt("md5-test-secret"));c.put("privateKey",cipher.encrypt(privateKey));c.put("publicKey",publicKey);c.put("sandboxPrivateKey",cipher.encrypt(privateKey));c.put("sandboxPublicKey",publicKey);c.put("sandboxApiKey",cipher.encrypt("sk_test_mock"));c.put("sandboxWebhookSecret",cipher.encrypt("whsec_test"));c.put("sandboxStoreId","store_test");c.put("products",List.of(Map.of("planCode",code,"sandboxProductId","prod_test","productId","prod_live")));
    jdbc.update("update system_payment_settings set enabled=true,gateway_configs=?::jsonb,payment_methods=?::jsonb",PaymentGateways.write(Map.of(gateway,c)),PaymentGateways.write(List.of(Map.of("provider",gateway,"type",gateway.equals("stripe")?"card":gateway.equals("epay")?"alipay":"checkout","name","测试支付","minAmountMinor",0))));
  }
  void configureDirect(String gateway){
    provider=gateway;var c=new LinkedHashMap<String,Object>();c.put("enabled",true);c.put("notifyUrl","https://api.test/api/user/payments/webhooks/"+gateway);
    String type;
    if(gateway.equals("wechat")){c.put("testMode",false);c.put("appId","wechat-app");c.put("merchantId","merchant");c.put("serialNumber","merchant-cert");c.put("publicKeyId","wechat-public-key");c.put("privateKey",cipher.encrypt(privateKey));c.put("apiV3Key",cipher.encrypt("0123456789abcdef0123456789abcdef"));c.put("publicKey",publicKey);type="native";}
    else {c.put("testMode",true);c.put("sandboxAppId","alipay-app");c.put("sandboxSellerId","seller");c.put("sandboxPrivateKey",cipher.encrypt(privateKey));c.put("sandboxPublicKey",publicKey);type="page";}
    jdbc.update("update system_payment_settings set enabled=true,gateway_configs=?::jsonb,payment_methods=?::jsonb",PaymentGateways.write(Map.of(gateway,c)),PaymentGateways.write(List.of(Map.of("provider",gateway,"type",type,"name","直连测试支付","icon",gateway,"minAmountMinor",0))));
  }
  String method(){return provider+":"+(provider.equals("stripe")?"card":provider.equals("epay")?"alipay":provider.equals("wechat")?"native":provider.equals("alipay")?"page":"checkout");}
  PaymentGateways.Reply send(String verb,String url,Map<String,String> headers,String body)throws Exception{
    calls.incrementAndGet();if(crashCheckout&&verb.equals("POST")&&url.contains("creem"))throw new AssertionError("simulated process exit");if(failCheckout&&verb.equals("POST")&&url.contains("creem"))throw new java.io.IOException("ambiguous checkout");if(failTransport)throw new java.io.IOException("simulated timeout");
    Object response;
    if(url.startsWith("https://api.mch.weixin.qq.com")){
      String timestamp=Long.toString(Instant.now().getEpochSecond()),nonce="mock-response-nonce";String responseBody;
      if(verb.equals("POST")){var request=PaymentGateways.JSON.readTree(body);assertTrue(headers.get("Authorization").contains("serial_no=\"merchant-cert\""));assertFalse(headers.containsKey("Wechatpay-Serial"));assertEquals(32,request.path("out_trade_no").asText().length());responseBody=PaymentGateways.write(Map.of("code_url","weixin://wxpay/bizpayurl?pr=mock"));}
      else {String compact=java.net.URI.create(url).getPath().split("/")[5];UUID orderId=PaymentGateways.parseOrderId(compact);responseBody=PaymentGateways.write(Map.of("appid","wechat-app","mchid","merchant","out_trade_no",compact,"transaction_id","wx_"+orderId,"trade_state","SUCCESS","amount",Map.of("total",1000,"currency","CNY")));}
      String signature=PaymentGateways.rsaSign(timestamp+"\n"+nonce+"\n"+responseBody+"\n",privateKey);return new PaymentGateways.Reply(200,responseBody,Map.of("Wechatpay-Timestamp",List.of(timestamp),"Wechatpay-Nonce",List.of(nonce),"Wechatpay-Signature",List.of(signature),"Wechatpay-Serial",List.of("wechat-public-key")));
    }
    if(url.contains("openapi-sandbox.dl.alipaydev.com")){
      var fields=PaymentGateways.parseForm(body);assertEquals("alipay.trade.query",fields.get("method"));PaymentGateways.rsaVerify(PaymentGateways.canonical(fields),fields.get("sign"),publicKey);var biz=PaymentGateways.JSON.readTree(fields.get("biz_content"));String compact=biz.path("out_trade_no").asText();var data=new LinkedHashMap<String,Object>();data.put("code","10000");data.put("out_trade_no",compact);data.put("trade_no","ali_"+compact);data.put("trade_status","TRADE_SUCCESS");data.put("total_amount","10.00");String signedContent=PaymentGateways.write(data),envelope=PaymentGateways.write(Map.of("alipay_trade_query_response",data,"sign",PaymentGateways.rsaSign(signedContent,privateKey)));assertEquals(signedContent,PaymentGateways.rawJsonValue(envelope,"alipay_trade_query_response"));PaymentGateways.rsaVerify(signedContent,PaymentGateways.JSON.readTree(envelope).path("sign").asText(),publicKey);return new PaymentGateways.Reply(200,envelope,Map.of());
    }
    if(url.contains("/prices/")){response=Map.of("active",true,"unit_amount",1000,"currency","cny","type","one_time","livemode",false);}
    else if(url.contains("/products?")){response=Map.of("price",1000,"currency","CNY","billing_type","onetime");}
    else if(url.contains("stripe")){
      var fields=PaymentGateways.parseForm(body);assertEquals("card",fields.get("payment_method_types[0]"));assertEquals("1",fields.get("line_items[0][quantity]"));assertTrue(headers.get("Idempotency-Key").startsWith("dreamspace:"));response=Map.of("id","cs_"+fields.get("client_reference_id"),"url","https://checkout.stripe.test/session");
    }else if(url.contains("creem")){var request=PaymentGateways.JSON.readTree(body);assertEquals("prod_test",request.path("product_id").asText());response=Map.of("id","ch_"+request.path("request_id").asText(),"checkout_url","https://checkout.creem.test/session");}
    else if(url.contains("waffo.ai")){
      String path=java.net.URI.create(url).getPath();PaymentGateways.rsaVerify("POST\n"+path+"\n"+headers.get("X-Timestamp")+"\n"+body,headers.get("X-Signature"),publicKey);assertNotNull(headers.get("X-Idempotency-Key"));
      if(url.contains("issue-session-token"))response=Map.of("data",Map.of("token","buyer-token"));else {var request=PaymentGateways.JSON.readTree(body);assertEquals("CNY",request.path("currency").asText());assertEquals("10.00",request.path("priceSnapshot").path("amount").asText());response=Map.of("data",Map.of("sessionId","sess_"+request.path("orderMerchantExternalId").asText(),"checkoutUrl","https://checkout.waffo.test/session"));}
    }else {PaymentGateways.rsaVerify(body,headers.get("X-SIGNATURE"),publicKey);var request=PaymentGateways.JSON.readTree(body);assertEquals("CNY",request.path("orderCurrency").asText());response=Map.of("code","0","data",Map.of("merchantOrderId",request.path("merchantOrderId").asText(),"acquiringOrderId","acq_"+request.path("merchantOrderId").asText(),"orderAction",PaymentGateways.write(Map.of("webUrl","https://checkout.waffo.test/pay"))));}
    return new PaymentGateways.Reply(200,PaymentGateways.write(response),Map.of());
  }
  Map<String,Object> create(String key){return service.create(user,plan,method(),key);}
  record Event(String raw,String signature,Map<String,String> headers,UUID directId){Event(String raw,String signature){this(raw,signature,Map.of(),null);}}
  Event event(UUID id,String eventId,long amount)throws Exception{
    Object root;String ref=Objects.toString(jdbc.queryForObject("select provider_order_id from payment_orders where id=?",String.class,id),"");
    switch(provider){
      case "epay"->{var params=new TreeMap<String,String>(Map.of("pid","merchant","type","alipay","out_trade_no",id.toString(),"trade_no","epay_"+id,"trade_status","TRADE_SUCCESS","money",PaymentGateways.money(amount)));params.put("sign",PaymentGateways.digest("MD5",PaymentGateways.canonical(params)+"md5-test-secret"));params.put("sign_type","MD5");return new Event(PaymentGateways.form(params),"");}
      case "alipay"->{var params=new TreeMap<String,String>(Map.of("app_id","alipay-app","seller_id","seller","out_trade_no",PaymentGateways.compactOrderId(id),"trade_no","ali_"+id,"trade_status","TRADE_SUCCESS","total_amount",PaymentGateways.money(amount),"sign_type","RSA2"));params.put("sign",PaymentGateways.rsaSign(PaymentGateways.canonical(params),privateKey));return new Event(PaymentGateways.form(params),"");}
      case "wechat"->{return wechatEvent(id,eventId,amount);}
      case "stripe"->root=Map.of("id",eventId,"type","checkout.session.completed","livemode",false,"data",Map.of("object",Map.of("id",ref,"currency","cny","amount_total",amount,"payment_status","paid","metadata",Map.of("order_id",id.toString()))));
      case "creem"->root=Map.of("id",eventId,"eventType","checkout.completed","object",Map.of("id",ref,"request_id",id.toString(),"mode","test","product",Map.of("id","prod_test"),"order",Map.of("currency","CNY","amount",amount,"status","paid")));
      case "waffo_pancake"->root=Map.of("id",eventId,"eventType","order.completed","mode","test","storeId","store_test","data",Map.of("orderId","ord_"+id,"orderMerchantExternalId",id.toString(),"merchantProvidedBuyerIdentity",user.toString(),"currency","CNY","amount",PaymentGateways.money(amount)));
      default->root=Map.of("eventType","PAYMENT_NOTIFICATION","result",Map.of("merchantOrderId",id.toString(),"paymentRequestId",id.toString(),"acquiringOrderId",ref,"merchantInfo",Map.of("merchantId","merchant"),"orderStatus","PAY_SUCCESS","orderCurrency","CNY","orderAmount",PaymentGateways.money(amount)));
    }
    return signed(PaymentGateways.write(root));
  }
  Event signed(String raw)throws Exception{String timestamp=String.valueOf(provider.equals("waffo_pancake")?System.currentTimeMillis():Instant.now().getEpochSecond());String signature=switch(provider){case "stripe"->"t="+timestamp+",v1="+PaymentGateways.hmac(timestamp+"."+raw,"whsec_test");case "creem"->PaymentGateways.hmac(raw,"whsec_test");case "waffo_pancake"->"t="+timestamp+",v1="+PaymentGateways.rsaSign(timestamp+"."+raw,privateKey);default->PaymentGateways.rsaSign(raw,privateKey);};return new Event(raw,signature);}
  Event wechatEvent(UUID id,String eventId,long amount)throws Exception{
    String nonce="123456789012",aad="transaction",apiKey="0123456789abcdef0123456789abcdef";
    String compact=PaymentGateways.compactOrderId(id);String plain=PaymentGateways.write(Map.of("appid","wechat-app","mchid","merchant","out_trade_no",compact,"transaction_id","wx_"+id,"trade_state","SUCCESS","amount",Map.of("total",amount,"currency","CNY")));
    Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");aes.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(apiKey.getBytes(StandardCharsets.UTF_8),"AES"),new GCMParameterSpec(128,nonce.getBytes(StandardCharsets.UTF_8)));aes.updateAAD(aad.getBytes(StandardCharsets.UTF_8));String ciphertext=Base64.getEncoder().encodeToString(aes.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
    String raw=PaymentGateways.write(Map.of("id",eventId,"event_type","TRANSACTION.SUCCESS","resource",Map.of("algorithm","AEAD_AES_256_GCM","nonce",nonce,"associated_data",aad,"ciphertext",ciphertext)));String timestamp=Long.toString(Instant.now().getEpochSecond()),signature=PaymentGateways.rsaSign(timestamp+"\n"+nonce+"\n"+raw+"\n",privateKey);
    return new Event(raw,"",Map.of("Wechatpay-Timestamp",timestamp,"Wechatpay-Nonce",nonce,"Wechatpay-Signature",signature,"Wechatpay-Serial","wechat-public-key"),id);
  }
  void deliver(Event e){service.webhook(provider,e.signature,e.raw,e.headers,e.directId);}
  long balance(){return jdbc.queryForObject("select available_points from credit_accounts where user_id=?",Long.class,user);}
  @ParameterizedTest @ValueSource(strings={"creem","waffo_pancake","waffo"})
  void emailCheckoutRequiresLinkBeforeANewOrderButExistingOrderKeepsItsSnapshot(String gateway) throws Exception {
    configure(gateway);
    var old = create("original");
    int sent = calls.get();
    jdbc.update("update users set email=null,password_hash=null where id=?",user);
    assertEquals(true,service.methods(user).getFirst().get("requiresEmailLink"));
    assertEquals(false,service.methods(other).getFirst().get("requiresEmailLink"));
    assertEquals(409,assertThrows(ResponseStatusException.class,()->create("next")).getStatusCode().value());
    assertEquals(1,jdbc.queryForObject("select count(*) from payment_orders",Integer.class));
    assertEquals(old.get("id"),create("original").get("id"));
    assertEquals(sent,calls.get());
    deliver(event((UUID) old.get("id"),"evt_old",1000));
    assertEquals(500,balance());
    jdbc.update("update users set email='linked@example.test',password_hash='test' where id=?",user);
    assertEquals(false,service.methods(user).getFirst().get("requiresEmailLink"));
    assertNotEquals(old.get("id"),create("next").get("id"));
  }

  @ParameterizedTest @ValueSource(strings={"stripe","epay","wechat","alipay"})
  void emailLessAccountsCanUseOtherGateways(String gateway) throws Exception {
    if (Set.of("wechat","alipay").contains(gateway)) configureDirect(gateway); else configure(gateway);
    jdbc.update("update users set email=null,password_hash=null where id=?",user);
    assertEquals(false,service.methods(user).getFirst().get("requiresEmailLink"));
    var id = (UUID) create("without-email").get("id");
    assertEquals(id,create("without-email").get("id"));
    var callback = event(id,"evt_without_email",1000);
    deliver(callback);
    deliver(callback);
    assertEquals(500,balance());
  }

  @ParameterizedTest @ValueSource(strings={"epay","stripe","creem","waffo_pancake","waffo"}) void fullCheckoutCreditsOnceAndSurvivesConfigurationChanges(String gateway)throws Exception{
    configure(gateway);var order=create("purchase");UUID id=(UUID)order.get("id");assertNotNull(order.get("checkout_url"));int sent=calls.get();assertEquals(id,create("purchase").get("id"));assertEquals(sent,calls.get());
    Event event=event(id,"evt_first",1000);jdbc.update("update system_payment_settings set enabled=false,gateway_configs='{}'::jsonb,payment_methods='[]'::jsonb");deliver(event);deliver(event);
    assertEquals(500,balance());assertEquals("credited",service.order(user,id).get("status"));assertEquals(1,jdbc.queryForObject("select count(*) from credit_transactions where type='recharge'",Integer.class));assertEquals(1,jdbc.queryForObject("select count(*) from subscriptions where user_id=?",Integer.class,user));assertEquals(1,jdbc.queryForObject("select count(*) from payment_events where processed_at is not null",Integer.class));
    assertThrows(ResponseStatusException.class,()->service.order(other,id));assertTrue(service.orders(other,null,20).get("items") instanceof List<?> list&&list.isEmpty());
  }
  @ParameterizedTest @ValueSource(strings={"epay","stripe","creem","waffo_pancake","waffo"}) void wrongAmountNeverCredits(String gateway)throws Exception{configure(gateway);UUID id=(UUID)create("bad-amount").get("id");Event wrong=event(id,"evt_wrong",999);assertThrows(ResponseStatusException.class,()->deliver(wrong));assertEquals(0,balance());assertEquals(0,jdbc.queryForObject("select count(*) from payment_events",Integer.class));deliver(event(id,"evt_good",1000));assertEquals(500,balance());}
  @ParameterizedTest @ValueSource(strings={"stripe","creem","waffo_pancake","waffo"}) void forgedSignaturesAndCurrencyMismatchFail(String gateway)throws Exception{configure(gateway);UUID id=(UUID)create("forge").get("id");var event=event(id,"evt_good",1000);assertThrows(ResponseStatusException.class,()->service.webhook(provider,"forged",event.raw));var wrong=signed(event.raw.replace("CNY","USD").replace("cny","usd"));assertThrows(ResponseStatusException.class,()->deliver(wrong));assertEquals(0,balance());}
  @Test void accountingFailureRollsBackEventAndEntireLedgerThenRetrySucceeds()throws Exception{UUID id=(UUID)create("rollback").get("id");Event e=event(id,"evt_retry",1000);jdbc.update("delete from credit_accounts where user_id=?",user);assertThrows(IllegalStateException.class,()->deliver(e));assertEquals(0,jdbc.queryForObject("select count(*) from subscriptions where user_id=?",Integer.class,user));assertEquals(0,jdbc.queryForObject("select count(*) from payment_events",Integer.class));assertEquals(0,jdbc.queryForObject("select count(*) from credit_transactions where type='recharge'",Integer.class));jdbc.update("insert into credit_accounts(user_id) values(?)",user);deliver(e);assertEquals(500,balance());}
  @Test void idempotencyIsBoundToUserPlanAndMethodAndCanRecoverTimeout(){failTransport=true;assertThrows(ResponseStatusException.class,()->create("retry"));assertEquals(1,jdbc.queryForObject("select count(*) from payment_orders",Integer.class));failTransport=false;var order=create("retry");assertNotNull(order.get("checkout_url"));assertEquals(1,jdbc.queryForObject("select count(*) from payment_orders",Integer.class));assertThrows(ResponseStatusException.class,()->service.create(user,UUID.randomUUID(),method(),"retry"));assertThrows(ResponseStatusException.class,()->service.create(user,plan,"stripe:alipay","retry"));var otherOrder=service.create(other,plan,method(),"retry");assertNotEquals(order.get("id"),otherOrder.get("id"));}
  @Test void concurrentCheckoutAndCallbacksAreSerialized()throws Exception{
    var pool=Executors.newFixedThreadPool(6);try{var jobs=new ArrayList<Callable<Map<String,Object>>>();for(int i=0;i<6;i++)jobs.add(()->create("parallel"));var futures=pool.invokeAll(jobs);UUID id=(UUID)futures.getFirst().get().get("id");for(var f:futures)assertEquals(id,f.get().get("id"));assertEquals(2,calls.get()); // price lookup + checkout
      var e=event(id,"evt_parallel",1000);var notifications=new ArrayList<Callable<Void>>();for(int i=0;i<6;i++)notifications.add(()->{deliver(e);return null;});for(var f:pool.invokeAll(notifications))f.get();assertEquals(500,balance());
    }finally{pool.shutdownNow();}
  }
  @Test void unavailableMethodsAreNotAdvertisedAndDoNotCreateOrders(){jdbc.update("update system_payment_settings set gateway_configs='{}'::jsonb");assertTrue(service.methods(user).isEmpty());assertThrows(ResponseStatusException.class,()->create("disabled"));assertEquals(0,jdbc.queryForObject("select count(*) from payment_orders",Integer.class));}
  @ParameterizedTest @ValueSource(strings={"stripe","creem","waffo_pancake"}) void environmentMismatchCannotCrossCredit(String gateway)throws Exception{configure(gateway);UUID id=(UUID)create("environment").get("id");Event e=event(id,"evt_environment",1000);String raw=provider.equals("stripe")?e.raw.replace("\"livemode\":false","\"livemode\":true"):e.raw.replace("\"mode\":\"test\"","\"mode\":\"prod\"");assertNotEquals(e.raw,raw);var mismatch=signed(raw);assertThrows(ResponseStatusException.class,()->deliver(mismatch));assertEquals(0,balance());}
  @Test void pancakeBuyerAndStoreAreVerified()throws Exception{configure("waffo_pancake");UUID id=(UUID)create("buyer").get("id");Event e=event(id,"evt_buyer",1000);for(String raw:List.of(e.raw.replace(user.toString(),other.toString()),e.raw.replace("store_test","wrong_store"))){var mismatch=signed(raw);assertThrows(ResponseStatusException.class,()->deliver(mismatch));}assertEquals(0,balance());}
  @Test void lateSuccessIsAcceptedAndLaterFailuresCannotUndoCredit()throws Exception{UUID id=(UUID)create("late").get("id");Event e=event(id,"evt_success",1000);var failed=signed(e.raw.replace("evt_success","evt_failed").replace("checkout.session.completed","checkout.session.expired").replace("\"payment_status\":\"paid\"","\"payment_status\":\"unpaid\""));deliver(failed);assertEquals("failed",service.order(user,id).get("status"));deliver(e);assertEquals(500,balance());deliver(signed(failed.raw.replace("evt_failed","evt_later")));assertEquals("credited",service.order(user,id).get("status"));assertEquals(500,balance());}
  @Test void validSignatureForWrongSessionOrProviderNeverCredits()throws Exception{UUID id=(UUID)create("session").get("id");Event e=event(id,"evt_session",1000);var mismatch=signed(e.raw.replace("cs_"+id,"wrong_session"));assertThrows(ResponseStatusException.class,()->deliver(mismatch));assertThrows(ResponseStatusException.class,()->service.webhook("creem",e.signature,e.raw));assertEquals(0,balance());}
  @Test void staleTimestampFailsAndRotationAcceptsAnyValidStripeSignature()throws Exception{UUID id=(UUID)create("timestamp").get("id");Event e=event(id,"evt_time",1000);String old="1";assertThrows(ResponseStatusException.class,()->service.webhook(provider,"t="+old+",v1="+PaymentGateways.hmac(old+"."+e.raw,"whsec_test"),e.raw));service.webhook(provider,e.signature+",v1=invalid",e.raw);assertEquals(500,balance());}

  @Test void wechatNativeUsesSignedCheckoutResponseAndEncryptedNoticeCreditsOnce()throws Exception{
    configureDirect("wechat");var order=create("wechat-native");UUID id=(UUID)order.get("id");assertEquals("qr",((Map<?,?>)order.get("checkout_action")).get("type"));assertTrue(jdbc.queryForObject("select provider_order_id is null from payment_orders where id=?",Boolean.class,id));
    Event notice=event(id,"wx_evt_1",1000);deliver(notice);deliver(notice);assertEquals(500,balance());assertEquals("credited",service.order(user,id).get("status"));assertEquals(1,jdbc.queryForObject("select count(*) from credit_transactions where type='recharge'",Integer.class));
  }
  @Test void alipayPageCreatesSignedBrowserPostAndLooksUpCallbackByOutTradeNo()throws Exception{
    configureDirect("alipay");var order=create("alipay-page");UUID id=(UUID)order.get("id");assertNull(order.get("checkout_url"));var action=(Map<?,?>)order.get("checkout_action");assertEquals("form-post",action.get("type"));var fields=(Map<?,?>)action.get("fields");var biz=PaymentGateways.JSON.readTree((String)fields.get("biz_content"));assertEquals(PaymentGateways.compactOrderId(id),biz.path("out_trade_no").asText());
    Event notice=event(id,"ali_evt_1",1000);service.webhook("alipay",null,notice.raw,Map.of(),null);service.webhook("alipay",null,notice.raw,Map.of(),null);assertEquals(500,balance());assertEquals("credited",service.order(user,id).get("status"));
  }
  @Test void directPaymentQueryUsesVerifiedProviderStateForRecovery()throws Exception{
    configureDirect("alipay");UUID id=(UUID)create("alipay-query").get("id");assertEquals("credited",service.resume(user,id).get("status"));assertEquals(500,balance());
  }
  @Test void refundHoldCanBeIdempotentlyReleasedOrReclaimedWithoutChangingFifoRules()throws Exception{
    configure("epay");UUID id=(UUID)create("refund").get("id");deliver(event(id,"refund-paid",1000));var request=service.requestRefund(user,id,"test refund");UUID refund=(UUID)request.get("id");assertEquals(0,balance());assertEquals(500,jdbc.queryForObject("select refund_held_points from credit_accounts where user_id=?",Long.class,user));assertEquals(refund,service.requestRefund(user,id,"repeat").get("id"));
    var ledger=new com.dreamspace.shared.payment.PaymentRefundLedger(jdbc);var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));tx.executeWithoutResult(status->ledger.complete(refund,"rejected","test"));assertEquals(500,balance());assertEquals(0,jdbc.queryForObject("select refund_held_points from credit_accounts where user_id=?",Long.class,user));assertEquals(0,jdbc.queryForObject("select refunded_points from credit_grants where user_id=?",Long.class,user));assertEquals(1,jdbc.queryForObject("select count(*) from credit_transactions where type='refund_release'",Integer.class));
  }
  @Test void cashRefundOnlyReclaimsPurchasedPointsAndLeavesRewardsUntouched() throws Exception {
    configure("epay");
    var tx = new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    var rewards = new com.dreamspace.user.entitlement.RewardService(jdbc);
    tx.execute(s -> rewards.checkin(user));
    UUID order = (UUID)create("with-reward").get("id");
    deliver(event(order,"reward-and-purchase",1000));
    assertEquals(520,balance());
    UUID refund = (UUID)service.requestRefund(user,order,"test refund").get("id");
    assertEquals(20,balance());
    var ledger = new com.dreamspace.shared.payment.PaymentRefundLedger(jdbc);
    tx.executeWithoutResult(s -> ledger.complete(refund,"refunded","test"));
    assertEquals(20,balance());
    assertEquals(1,jdbc.queryForObject("select count(*) from credit_grants where source='reward' and granted_points=20 and refunded_points=0 and refund_held_points=0 and subscription_id is null",Integer.class));
    assertEquals(500,jdbc.queryForObject("select points from credit_transactions where type='payment_refund'",Integer.class));
  }

  @Test void completedRefundIsRecordedAndCannotBeCreditedBackAsAvailablePoints()throws Exception{
    configure("epay");UUID id=(UUID)create("refund-complete").get("id");deliver(event(id,"refund-paid-complete",1000));UUID refund=(UUID)service.requestRefund(user,id,"test refund").get("id");var ledger=new com.dreamspace.shared.payment.PaymentRefundLedger(jdbc);var tx=new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));tx.executeWithoutResult(status->ledger.complete(refund,"refunded","test"));assertEquals(0,balance());assertEquals(0,jdbc.queryForObject("select refund_held_points from credit_accounts where user_id=?",Long.class,user));assertEquals(500,jdbc.queryForObject("select refunded_points from credit_grants where user_id=?",Long.class,user));assertEquals("refunded",service.order(user,id).get("status"));assertEquals(1,jdbc.queryForObject("select count(*) from credit_transactions where type='payment_refund'",Integer.class));
  }

  @Test void uncertainCreemCheckoutCannotBePostedAgainButVerifiedCallbackCanStillCredit()throws Exception{configure("creem");failCheckout=true;assertThrows(ResponseStatusException.class,()->create("uncertain"));UUID id=jdbc.queryForObject("select id from payment_orders",UUID.class);assertTrue((Boolean)service.order(user,id).get("checkout_uncertain"));int attempts=calls.get();failCheckout=false;assertEquals(409,assertThrows(ResponseStatusException.class,()->create("uncertain")).getStatusCode().value());assertEquals(attempts,calls.get());var e=event(id,"evt_reconcile",1000);deliver(signed(e.raw.replace("\"id\":\"\"","\"id\":\"ch_reconciled\"")));assertEquals(500,balance());assertFalse((Boolean)service.order(user,id).get("checkout_uncertain"));}

  @Test void interruptedCreemProcessCannotCreateAnotherCheckoutAfterLeaseExpiry(){configure("creem");crashCheckout=true;assertThrows(AssertionError.class,()->create("crash"));jdbc.update("update payment_orders set checkout_started_at=now()-interval '5 minutes'");int attempts=calls.get();crashCheckout=false;assertEquals(409,assertThrows(ResponseStatusException.class,()->create("crash")).getStatusCode().value());assertEquals(attempts,calls.get());}

}
