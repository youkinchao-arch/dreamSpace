package com.dreamspace.user.payment;

import com.dreamspace.shared.config.SiteBrand;
import com.dreamspace.shared.payment.PaymentConfiguration;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.spec.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static com.dreamspace.shared.payment.PaymentConfiguration.*;

/** Wire protocols based on New API and the vendors' published SDKs. No SDK secrets in logs. */
final class PaymentGateways {
  static final ObjectMapper JSON=new ObjectMapper();
  record Reply(int status,String body,Map<String,List<String>> headers) {
    String header(String key){return headers.entrySet().stream().filter(e->e.getKey().equalsIgnoreCase(key)).flatMap(e->e.getValue().stream()).findFirst().orElse("");}
  }
  @FunctionalInterface interface Transport { Reply send(String method,String url,Map<String,String> headers,String body) throws Exception; }
  private final Transport transport;
  PaymentGateways(){this(new Network());}
  PaymentGateways(Transport transport){this.transport=transport;}
  static final class Network implements Transport {
    final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    public Reply send(String method,String url,Map<String,String> headers,String body)throws Exception{
      var builder=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20));headers.forEach(builder::header);
      builder.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
      var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
      try(var in=response.body()){byte[] bytes=in.readNBytes(262145);if(bytes.length>262144)throw new IOException("Payment response too large");return new Reply(response.statusCode(),new String(bytes,StandardCharsets.UTF_8),response.headers().map());}
    }
  }
  record Checkout(String reference,String url,Map<String,Object> action){
    Checkout(String reference,String url){this(reference,url,null);}
  }
  static final class UncertainCheckoutException extends Exception { UncertainCheckoutException(){super("Checkout result unknown");} }
  record Notice(UUID orderId,String eventId,String eventType,String reference,long amount,String currency,boolean paid,boolean failed,String acknowledgment,String responseSignature){}
  record Order(UUID id,UUID user,String email,String name,String planCode,long amount,long points,Instant createdAt,boolean test,Map<String,Object> config,Map<String,Object> method,String success,String cancel,String payerIp){
    Order(UUID id,UUID user,String email,String name,String planCode,long amount,long points,Instant createdAt,boolean test,Map<String,Object> config,Map<String,Object> method,String success,String cancel){this(id,user,email,name,planCode,amount,points,createdAt,test,config,method,success,cancel,"");}
  }

  Checkout create(String provider,Order order)throws Exception {
    return switch(provider){case "wechat"->new WechatPayments(transport).create(order);case "alipay"->new AlipayPayments(transport).create(order);case "epay"->epay(order);case "stripe"->stripe(order);case "creem"->creem(order);case "waffo_pancake"->pancake(order);case "waffo"->waffo(order);default->throw new IllegalArgumentException("Unknown payment provider");};
  }
  Notice query(String provider,Order order)throws Exception {
    return switch(provider){case "wechat"->new WechatPayments(transport).query(order);case "alipay"->new AlipayPayments(transport).query(order);default->throw new IllegalArgumentException("Unsupported payment query");};
  }
  private Checkout epay(Order o)throws Exception {
    var c=o.config;var params=new TreeMap<String,String>();String method=text(o.method,"type");
    params.put("pid",text(c,"merchantId"));params.put("type",method.equals("wechat")?"wxpay":method);
    params.put("out_trade_no",o.id.toString());params.put("notify_url",text(c,"notifyUrl"));params.put("return_url",fallback(text(c,"returnUrl"),o.success));params.put("name",o.name);params.put("money",money(o.amount));
    String algorithm="RSA".equals(text(c,"signType"))?"RSA":"MD5";
    if(algorithm.equals("RSA"))params.put("timestamp",String.valueOf(o.createdAt.getEpochSecond()));
    String input=canonical(params);params.put("sign",algorithm.equals("RSA")?rsaSign(input,text(c,"privateKey")):digest("MD5",input+text(c,"md5Key")));params.put("sign_type",algorithm);
    String endpoint=text(c,"endpoint").replaceAll("/+$","");
    return checkout(o.id.toString(),endpoint+"/submit.php?"+form(params));
  }
  private Checkout stripe(Order o)throws Exception {
    String key=selected(o.config,"apiKey");require(!key.isBlank());
    // Stripe test/live key prefixes are part of its public API contract.
    require(o.test?key.startsWith("sk_test_")||key.startsWith("rk_test_"):key.startsWith("sk_live_")||key.startsWith("rk_live_"));
    var headers=new LinkedHashMap<String,String>();headers.put("Authorization","Bearer "+key);headers.put("Content-Type","application/x-www-form-urlencoded");headers.put("Idempotency-Key","dreamspace:"+o.id);
    var body=new TreeMap<String,String>();body.put("mode","payment");body.put("success_url",o.success);body.put("cancel_url",o.cancel);body.put("client_reference_id",o.id.toString());body.put("metadata[order_id]",o.id.toString());body.put("line_items[0][quantity]","1");
    String method=text(o.method,"type");String stripeMethod=switch(method){case "wechat","wechat_pay"->"wechat_pay";case "alipay"->"alipay";default->"card";};
    body.put("payment_method_types[0]",stripeMethod);if(stripeMethod.equals("wechat_pay"))body.put("payment_method_options[wechat_pay][client]","web");
    String price=product(o.config,o.planCode);
    if(!price.isBlank()) {
      JsonNode p=call("GET","https://api.stripe.com/v1/prices/"+encode(price),Map.of("Authorization","Bearer "+key),null);
      require(p.path("active").asBoolean()&&units(p.path("unit_amount"))==o.amount&&p.path("currency").asText().equalsIgnoreCase("cny")&&p.path("type").asText().equals("one_time")&&p.path("livemode").asBoolean()==!o.test);
      body.put("line_items[0][price]",price);
    } else {body.put("line_items[0][price_data][currency]","cny");body.put("line_items[0][price_data][unit_amount]",String.valueOf(o.amount));body.put("line_items[0][price_data][product_data][name]",o.name);}
    JsonNode node=call("POST","https://api.stripe.com/v1/checkout/sessions",headers,form(body));
    return checkout(node.path("id").asText(),node.path("url").asText());
  }
  private Checkout creem(Order o)throws Exception {
    String base=o.test?"https://test-api.creem.io/v1":"https://api.creem.io/v1",product=product(o.config,o.planCode);
    require(!product.isBlank());var headers=Map.of("x-api-key",selected(o.config,"apiKey"),"Content-Type","application/json");
    JsonNode p=call("GET",base+"/products?product_id="+encode(product),headers,null);
    require(units(p.path("price"))==o.amount&&p.path("currency").asText().equalsIgnoreCase("cny")&&Set.of("onetime","one_time").contains(p.path("billing_type").asText()));
    // request_id is a correlation ID; its deduplication is not guaranteed by the API contract.
    // An ambiguous POST must wait for the signed callback or merchant reconciliation.
    try {
    JsonNode node=call("POST",base+"/checkouts",headers,write(Map.of("product_id",product,"request_id",o.id.toString(),"units",1,"success_url",o.success,"customer",Map.of("email",o.email),"metadata",Map.of("order_id",o.id.toString()))));
    return checkout(node.path("id").asText(),node.path("checkout_url").asText());
    }catch(Exception failure){if(failure instanceof InterruptedException)Thread.currentThread().interrupt();throw new UncertainCheckoutException();}
  }
  private Checkout pancake(Order o)throws Exception {
    String product=product(o.config,o.planCode);require(!product.isBlank());
    // The SDK creates the session and buyer token separately, then appends #token.
    JsonNode session=pancakeCall(o,"/v1/actions/checkout/create-session",Map.of("productId",product,"currency","CNY","buyerEmail",o.email,"successUrl",fallback(text(o.config,"returnUrl"),o.success),"orderMerchantExternalId",o.id.toString(),"priceSnapshot",Map.of("amount",money(o.amount),"taxCategory","saas")));
    JsonNode token=pancakeCall(o,"/v1/actions/auth/issue-session-token",Map.of("productId",product,"buyerIdentity",o.user.toString()));
    return checkout(session.path("sessionId").asText(),session.path("checkoutUrl").asText()+"#token="+requiredToken(token));
  }
  private static String requiredToken(JsonNode token){String value=token.path("token").asText();require(!value.isBlank());return value;}
  private JsonNode pancakeCall(Order o,String path,Object value)throws Exception {
    String raw=write(value),timestamp=String.valueOf(Instant.now().getEpochSecond());
    String signature=rsaSign("POST\n"+path+"\n"+timestamp+"\n"+raw,text(o.config,"privateKey"));
    var headers=Map.of("Content-Type","application/json","X-Merchant-Id",text(o.config,"merchantId"),"X-Timestamp",timestamp,"X-Signature",signature,"X-Idempotency-Key",digest("SHA-256",o.id+":"+path));
    JsonNode root=call("POST","https://api.waffo.ai"+path,headers,raw);require(!root.path("errors").isArray()||root.path("errors").isEmpty());return root.path("data");
  }
  private Checkout waffo(Order o)throws Exception {
    String base=o.test?"https://api-sandbox.waffo.com/api/v1":"https://api.waffo.com/api/v1";
    var body=new TreeMap<String,Object>();body.put("paymentRequestId",o.id.toString());body.put("merchantOrderId",o.id.toString());body.put("orderAmount",money(o.amount));body.put("orderCurrency","CNY");body.put("orderDescription",o.name);body.put("orderRequestedAt",o.createdAt.toString());body.put("notifyUrl",text(o.config,"notifyUrl"));body.put("merchantInfo",Map.of("merchantId",text(o.config,"merchantId")));body.put("userInfo",Map.of("userId",o.user.toString(),"userEmail",o.email,"userTerminal","WEB"));body.put("goodsInfo",Map.of("goodsName",o.name,"appName",SiteBrand.NAME));body.put("paymentInfo",Map.of("productName","ONE_TIME_PAYMENT","payMethodType",text(o.method,"type"),"payMethodName",text(o.method,"payMethodName")));body.put("successRedirectUrl",fallback(text(o.config,"returnUrl"),o.success));body.put("failedRedirectUrl",o.cancel);
    String raw=write(body);Reply reply=transport.send("POST",base+"/order/create",Map.of("Content-Type","application/json","X-API-KEY",selected(o.config,"apiKey"),"X-SIGNATURE",rsaSign(raw,selected(o.config,"privateKey")),"X-API-VERSION","1.0.0"),raw);
    require(reply.status/100==2);if(!reply.header("X-SIGNATURE").isBlank())rsaVerify(reply.body,reply.header("X-SIGNATURE"),selected(o.config,"publicKey"));
    JsonNode root=JSON.readTree(reply.body);require(root.path("code").asText().equals("0"));JsonNode data=root.path("data");require(data.path("merchantOrderId").asText().equals(o.id.toString()));
    String action=data.path("orderAction").asText();String url=action.startsWith("{")?JSON.readTree(action).path("webUrl").asText():action;
    return checkout(data.path("acquiringOrderId").asText(o.id.toString()),url);
  }
  private JsonNode call(String method,String url,Map<String,String> headers,String body)throws Exception {
    Reply response=transport.send(method,url,headers,body);require(response.status/100==2);return JSON.readTree(response.body);
  }
  static String compactOrderId(UUID id){return id.toString().replace("-","");}
  static UUID parseOrderId(String value){
    if(value==null)throw new IllegalArgumentException("Missing merchant order number");
    if(value.matches("(?i)[0-9a-f]{32}"))value=value.substring(0,8)+"-"+value.substring(8,12)+"-"+value.substring(12,16)+"-"+value.substring(16,20)+"-"+value.substring(20);
    return UUID.fromString(value);
  }
  static UUID orderId(String provider,String raw) {
    try {if(Set.of("epay","alipay").contains(provider))return parseOrderId(parseForm(raw).get("out_trade_no"));JsonNode root=JSON.readTree(raw);
      String value=switch(provider){case "stripe"->root.path("data").path("object").path("metadata").path("order_id").asText(root.path("data").path("object").path("client_reference_id").asText());case "creem"->root.path("object").path("request_id").asText();case "waffo_pancake"->root.path("data").path("orderMerchantExternalId").asText();case "waffo"->root.path("result").path("merchantOrderId").asText();default->"";};return parseOrderId(value);
    }catch(Exception e){throw bad("回调订单标识无效");}
  }
  Notice verify(String provider,String raw,String signature,Order o,String expectedReference)throws Exception {return verify(provider,raw,signature,Map.of(),o,expectedReference);}
  Notice verify(String provider,String raw,String signature,Map<String,String> headers,Order o,String expectedReference)throws Exception {
    if(provider.equals("wechat"))return new WechatPayments(transport).notification(raw,headers,o);
    if(provider.equals("alipay"))return new AlipayPayments(transport).notification(raw,o);
    Map<String,Object> c=o.config;String id=o.id.toString(),event,type,ref,currency;long amount;boolean paid,failed=false;String ack="ok",responseSignature="";
    if(provider.equals("epay")) {
      var p=parseForm(raw);String sign=p.remove("sign"),alg=p.remove("sign_type"),configuredAlg="RSA".equals(text(c,"signType"))?"RSA":"MD5";require(configuredAlg.equalsIgnoreCase(alg));
      if(configuredAlg.equals("RSA"))rsaVerify(canonical(p),sign,text(c,"publicKey"));else equal(digest("MD5",canonical(p)+text(c,"md5Key")),sign);
      require(text(c,"merchantId").equals(p.get("pid")));String method=text(o.method,"type");require((method.equals("wechat")?"wxpay":method).equals(p.get("type")));
      ref=p.getOrDefault("trade_no","");require(!ref.isBlank());type=p.getOrDefault("trade_status","");event=ref+":"+type;currency="CNY";amount=minor(p.get("money"));paid=type.equals("TRADE_SUCCESS");ack="success";
    } else {
      JsonNode root=JSON.readTree(raw),data;
      switch(provider) {
        case "stripe" -> {
          verifyTimed(signature,raw,selected(c,"webhookSecret"),false,null);data=root.path("data").path("object");require(root.path("livemode").isBoolean()&&root.path("livemode").asBoolean()==!o.test);
          event=root.path("id").asText();type=root.path("type").asText();ref=data.path("id").asText();currency=data.path("currency").asText();amount=units(data.path("amount_total"));
          paid=Set.of("checkout.session.completed","checkout.session.async_payment_succeeded").contains(type)&&data.path("payment_status").asText().equals("paid");failed=Set.of("checkout.session.expired","checkout.session.async_payment_failed").contains(type);
        }
        case "creem" -> {
          equal(hmac(raw,selected(c,"webhookSecret")),signature);data=root.path("object");require(data.path("mode").asText().equals(o.test?"test":"prod"));
          event=root.path("id").asText();type=root.path("eventType").asText();ref=data.path("id").asText();JsonNode order=data.path("order");currency=order.path("currency").asText();amount=units(order.path("amount"));
          require(data.path("product").path("id").asText().equals(product(c,o.planCode)));if(order.has("amount_paid"))require(units(order.path("amount_paid"))==o.amount);paid=type.equals("checkout.completed")&&order.path("status").asText().equals("paid");
        }
        case "waffo_pancake" -> {
          verifyTimed(signature,raw,null,true,selected(c,"publicKey"));data=root.path("data");require(root.path("mode").asText().equals(o.test?"test":"prod")&&root.path("storeId").asText().equals(selected(c,"storeId"))&&data.path("merchantProvidedBuyerIdentity").asText().equals(o.user.toString()));
          event=root.path("id").asText();type=root.path("eventType").asText();ref=data.path("orderId").asText();currency=data.path("currency").asText();amount=minor(data.path("subtotal").asText(data.path("amount").asText()));paid=type.equals("order.completed");
          // Pancake session IDs differ from final ORD IDs; the signed external ID + buyer/store binds the order.
          expectedReference="";
        }
        case "waffo" -> {
          rsaVerify(raw,signature,selected(c,"publicKey"));data=root.path("result");require(data.path("merchantInfo").path("merchantId").asText().equals(text(c,"merchantId"))&&data.path("paymentRequestId").asText().equals(id));
          type=root.path("eventType").asText();ref=data.path("acquiringOrderId").asText();currency=data.path("orderCurrency").asText();amount=minor(data.path("orderAmount").asText());String status=data.path("orderStatus").asText();event=ref+":"+status;paid=type.equals("PAYMENT_NOTIFICATION")&&status.equals("PAY_SUCCESS");failed=type.equals("PAYMENT_NOTIFICATION")&&status.equals("ORDER_CLOSE");
          ack="{\"message\":\"success\"}";responseSignature=rsaSign(ack,selected(c,"privateKey"));
        }
        default -> throw bad("支付回调渠道无效");
      }
    }
    require(event!=null&&!event.isBlank()&&event.length()<=255&&type!=null&&!type.isBlank()&&type.length()<=128&&ref!=null&&!ref.isBlank());
    if(!Set.of("epay","waffo_pancake","wechat","alipay").contains(provider)&&expectedReference!=null&&!expectedReference.isBlank())require(expectedReference.equals(ref));
    if(paid||failed)require(amount==o.amount&&currency.equalsIgnoreCase("CNY"));
    return new Notice(o.id,event,type,ref,amount,currency,paid,failed,ack,responseSignature);
  }
  private static Checkout checkout(String ref,String url){require(ref!=null&&!ref.isBlank()&&ref.length()<=255&&url!=null&&!url.isBlank()&&url.length()<=2000);PaymentConfiguration.url(url);return new Checkout(ref,url);}
  static String rawJsonValue(String json,String wanted){
    try {
      int i=skipWhitespace(json,0);if(i>=json.length()||json.charAt(i++)!='{')throw new IllegalArgumentException();String found=null;
      while(true){i=skipWhitespace(json,i);if(i>=json.length())throw new IllegalArgumentException();if(json.charAt(i)=='}'){i++;break;}
        if(json.charAt(i)!='\"')throw new IllegalArgumentException();int keyStart=i;int keyEnd=quotedEnd(json,i);String key=JSON.readValue(json.substring(keyStart,keyEnd),String.class);i=skipWhitespace(json,keyEnd);if(i>=json.length()||json.charAt(i++)!=':')throw new IllegalArgumentException();i=skipWhitespace(json,i);int valueStart=i;int valueEnd=rawJsonValueEnd(json,i);
        if(wanted.equals(key)){if(found!=null)throw new IllegalArgumentException();found=json.substring(valueStart,valueEnd);}i=skipWhitespace(json,valueEnd);if(i<json.length()&&json.charAt(i)==','){i++;continue;}if(i<json.length()&&json.charAt(i)=='}'){i++;break;}throw new IllegalArgumentException();
      }
      if(skipWhitespace(json,i)!=json.length()||found==null)throw new IllegalArgumentException();return found;
    }catch(Exception invalid){throw unauthorized();}
  }
  private static int rawJsonValueEnd(String json,int start){
    if(start>=json.length())throw new IllegalArgumentException();char first=json.charAt(start);
    if(first=='\"')return quotedEnd(json,start);
    if(first=='{'||first=='['){int depth=0;boolean quoted=false,escaped=false;for(int i=start;i<json.length();i++){char ch=json.charAt(i);if(quoted){if(escaped)escaped=false;else if(ch=='\\')escaped=true;else if(ch=='\"')quoted=false;continue;}if(ch=='\"'){quoted=true;continue;}if(ch=='{'||ch=='[')depth++;else if(ch=='}'||ch==']'){if(--depth==0)return i+1;}}throw new IllegalArgumentException();}
    int i=start;while(i<json.length()&&json.charAt(i)!=','&&json.charAt(i)!='}'&&json.charAt(i)!=']')i++;while(i>start&&Character.isWhitespace(json.charAt(i-1)))i--;if(i==start)throw new IllegalArgumentException();return i;
  }
  private static int quotedEnd(String json,int start){boolean escaped=false;for(int i=start+1;i<json.length();i++){char ch=json.charAt(i);if(escaped)escaped=false;else if(ch=='\\')escaped=true;else if(ch=='\"')return i+1;}throw new IllegalArgumentException();}
  private static int skipWhitespace(String text,int i){while(i<text.length()&&Character.isWhitespace(text.charAt(i)))i++;return i;}
  static Map<String,String> parseForm(String raw) {
    var result=new TreeMap<String,String>();if(raw==null||raw.length()>65536)throw bad("支付回调过大");
    for(String part:raw.split("&")) {String[] pair=part.split("=",2);String key=URLDecoder.decode(pair[0],StandardCharsets.UTF_8),value=pair.length==2?URLDecoder.decode(pair[1],StandardCharsets.UTF_8):"";if(result.putIfAbsent(key,value)!=null)throw bad("回调参数重复");}return result;
  }
  static String canonical(Map<String,String> p){return p.entrySet().stream().filter(e->e.getValue()!=null&&!e.getValue().isEmpty()&&!Set.of("sign","sign_type").contains(e.getKey())).sorted(Map.Entry.comparingByKey()).map(e->e.getKey()+"="+e.getValue()).collect(java.util.stream.Collectors.joining("&"));}
  static String form(Map<String,String> params){return params.entrySet().stream().map(e->encode(e.getKey())+"="+encode(e.getValue())).collect(java.util.stream.Collectors.joining("&"));}
  static String encode(String value){return URLEncoder.encode(value,StandardCharsets.UTF_8);}
  static long units(JsonNode value){require(value.isIntegralNumber()&&value.canConvertToLong());return value.longValue();}
  static String money(long minor){return BigDecimal.valueOf(minor,2).toPlainString();}
  static long minor(String value){try{return new BigDecimal(value).movePointRight(2).longValueExact();}catch(Exception e){throw bad("回调金额无效");}}
  static String write(Object value){try{return JSON.writeValueAsString(value);}catch(Exception e){throw new IllegalArgumentException("支付数据格式无效");}}
  static String fallback(String value,String fallback){return value==null||value.isBlank()?fallback:value;}
  static String digest(String algorithm,String value)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(value.getBytes(StandardCharsets.UTF_8)));}
  static String hmac(String raw,String secret)throws Exception {require(secret!=null&&!secret.isBlank());var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));return HexFormat.of().formatHex(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));}
  static void equal(String a,String b){if(a==null||b==null||!MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8)))throw unauthorized();}
  static void verifyTimed(String header,String raw,String secret,boolean millis,String publicKey)throws Exception {
    if(header==null)throw unauthorized();String timestamp=null;var signatures=new ArrayList<String>();
    for(String item:header.split(",")){String[] part=item.trim().split("=",2);if(part.length==2){if(part[0].equals("t"))timestamp=part[1];if(part[0].equals("v1"))signatures.add(part[1]);}}
    try{long now=millis?System.currentTimeMillis():Instant.now().getEpochSecond(),time=Long.parseLong(timestamp);if(time<now-(millis?300000:300)||time>now+(millis?300000:300))throw unauthorized();}catch(NumberFormatException e){throw unauthorized();}
    String input=timestamp+"."+raw;for(String sig:signatures)try{if(publicKey==null)equal(hmac(input,secret),sig);else rsaVerify(input,sig,publicKey);return;}catch(ResponseStatusException e){/* Stripe may send multiple signatures during rotation. */}throw unauthorized();
  }
  static byte[] keyBytes(String key){return Base64.getDecoder().decode(key.replaceAll("-----[^-]+-----","").replaceAll("\\s", ""));}
  static String rsaSign(String raw,String key)throws Exception {
    var factory=KeyFactory.getInstance("RSA");byte[] bytes=keyBytes(key);if(key.contains("BEGIN RSA PRIVATE KEY"))bytes=sequence(concat(new byte[]{2,1,0},new byte[]{48,13,6,9,42,(byte)134,72,(byte)134,(byte)247,13,1,1,1,5,0},der(4,bytes)));
    var signature=Signature.getInstance("SHA256withRSA");signature.initSign(factory.generatePrivate(new PKCS8EncodedKeySpec(bytes)));signature.update(raw.getBytes(StandardCharsets.UTF_8));return Base64.getEncoder().encodeToString(signature.sign());
  }
  static void rsaVerify(String raw,String sig,String key) {
    try {PublicKey publicKey;byte[] bytes=keyBytes(key);if(key.contains("BEGIN CERTIFICATE"))publicKey=CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(bytes)).getPublicKey();else {if(key.contains("BEGIN RSA PUBLIC KEY"))bytes=sequence(concat(new byte[]{48,13,6,9,42,(byte)134,72,(byte)134,(byte)247,13,1,1,1,5,0},der(3,concat(new byte[]{0},bytes))));publicKey=KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(bytes));}
      var verifier=Signature.getInstance("SHA256withRSA");verifier.initVerify(publicKey);verifier.update(raw.getBytes(StandardCharsets.UTF_8));if(!verifier.verify(Base64.getDecoder().decode(sig)))throw unauthorized();
    }catch(Exception e){throw unauthorized();}
  }
  private static byte[] sequence(byte[] bytes){return der(48,bytes);}
  private static byte[] der(int tag,byte[] bytes){int length=bytes.length;byte[] header=length<128?new byte[]{(byte)tag,(byte)length}:length<256?new byte[]{(byte)tag,(byte)129,(byte)length}:new byte[]{(byte)tag,(byte)130,(byte)(length>>8),(byte)length};return concat(header,bytes);}
  private static byte[] concat(byte[]...parts){var out=new ByteArrayOutputStream();for(var part:parts)out.writeBytes(part);return out.toByteArray();}
  static void require(boolean ok){if(!ok)throw bad("支付渠道数据与订单不一致或配置不可用");}
  static ResponseStatusException unauthorized(){return new ResponseStatusException(HttpStatus.UNAUTHORIZED,"支付回调签名无效");}
  static ResponseStatusException bad(String reason){return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);}
}
