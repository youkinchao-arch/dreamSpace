package com.dreamspace.user.payment;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.time.Instant;
import java.util.UUID;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.LinkedHashMap;
import com.dreamspace.shared.payment.PaymentConfiguration;
import com.dreamspace.shared.security.CredentialCipher;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PaymentNetworkTest {
 @Test void networkPreservesSignedBytesHeadersAndBoundsResponses()throws Exception{
  var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/checkout",exchange->{byte[] request=exchange.getRequestBody().readAllBytes();assertEquals("{\"name\":\"测试\"}",new String(request,StandardCharsets.UTF_8));assertEquals("test-signature",exchange.getRequestHeaders().getFirst("X-SIGNATURE"));exchange.getResponseHeaders().add("X-SIGNATURE","response-signature");byte[] body="{\"id\":\"checkout\"}".getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();});server.createContext("/too-large",exchange->{byte[] body=new byte[262145];exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();});server.start();try{var client=new PaymentGateways.Network();String base="http://127.0.0.1:"+server.getAddress().getPort();var response=client.send("POST",base+"/checkout",Map.of("X-SIGNATURE","test-signature"),"{\"name\":\"测试\"}");assertEquals(200,response.status());assertEquals("response-signature",response.header("X-SIGNATURE"));assertThrows(java.io.IOException.class,()->client.send("GET",base+"/too-large",Map.of(),null));}finally{server.stop(0);}
 }
 @Test void compactMerchantOrderNumbersStayWithinGatewayLimitsAndRoundTrip(){
  UUID id=UUID.randomUUID();String compact=PaymentGateways.compactOrderId(id);assertEquals(32,compact.length());assertEquals(id,PaymentGateways.parseOrderId(compact));assertEquals(id,PaymentGateways.orderId("alipay","out_trade_no="+compact));assertThrows(ResponseStatusException.class,()->PaymentGateways.orderId("alipay","out_trade_no="+compact+"&out_trade_no="+compact));
 }
 @Test void alipayGatewayCanBeAllowlistedAndRetainsHttpsValidation(){
  var cipher=new CredentialCipher(java.util.Base64.getEncoder().encodeToString(new byte[32]));var configs=new LinkedHashMap<String,Map<String,Object>>();
  PaymentConfiguration.merge(configs,Map.of("alipay",Map.of("gatewayUrl","https://openapi.example/gateway.do")),cipher);
  assertEquals("https://openapi.example/gateway.do",configs.get("alipay").get("gatewayUrl"));
  assertThrows(IllegalArgumentException.class,()->PaymentConfiguration.merge(new LinkedHashMap<>(),Map.of("alipay",Map.of("gatewayUrl","http://public.example/gateway.do")),cipher));
 }
 @Test void wechatUsesMerchantCertificateSerialAndVerifiesSignedResponse()throws Exception{
  var pair=keys();String privateKey=java.util.Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),publicKey=java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());UUID id=UUID.randomUUID();
  Map<String,Object> config=Map.of("appId","app","merchantId","merchant","notifyUrl","https://api.example/wechat","privateKey",privateKey,"serialNumber","merchant-cert-serial","publicKeyId","wechat-public-key-id","publicKey",publicKey,"apiV3Key","0123456789abcdef0123456789abcdef","testMode",false);
  final PaymentGateways.Reply[] reply={null};var gateway=new WechatPayments((method,url,headers,body)->{assertEquals("POST",method);assertTrue(url.endsWith("/v3/pay/transactions/native"));assertTrue(headers.get("Authorization").contains("serial_no=\"merchant-cert-serial\""));assertFalse(headers.containsKey("Wechatpay-Serial"));assertEquals(32,PaymentGateways.JSON.readTree(body).path("out_trade_no").asText().length());assertEquals("CNY",PaymentGateways.JSON.readTree(body).path("amount").path("currency").asText());return reply[0];});
  String body="{\"code_url\":\"weixin://wxpay/bizpayurl?pr=test\"}",timestamp=Long.toString(Instant.now().getEpochSecond()),nonce="response-nonce";String signature=PaymentGateways.rsaSign(timestamp+"\n"+nonce+"\n"+body+"\n",privateKey);
  reply[0]=new PaymentGateways.Reply(200,body,Map.of("Wechatpay-Timestamp",List.of(timestamp),"Wechatpay-Nonce",List.of(nonce),"Wechatpay-Signature",List.of(signature),"Wechatpay-Serial",List.of("wechat-public-key-id")));
  var order=new PaymentGateways.Order(id,UUID.randomUUID(),"payer@example.test","Top-up","PLAN",1000,500,Instant.now(),false,config,Map.of("type","native"),"https://app.example/success","https://app.example/cancel","203.0.113.5");
  var checkout=gateway.create(order);assertEquals("qr",checkout.action().get("type"));assertEquals("weixin://wxpay/bizpayurl?pr=test",checkout.action().get("payload"));
  reply[0]=new PaymentGateways.Reply(200,body,Map.of("Wechatpay-Timestamp",List.of(timestamp),"Wechatpay-Nonce",List.of(nonce),"Wechatpay-Signature",List.of("forged"),"Wechatpay-Serial",List.of("wechat-public-key-id")));
  assertThrows(ResponseStatusException.class,()->gateway.create(order));
 }
 @Test void alipayQueryResponseMustBeVerifiedAndBoundToMerchantOrder()throws Exception{
  var pair=keys();String privateKey=java.util.Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),publicKey=java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());UUID id=UUID.randomUUID();
  Map<String,Object> config=Map.of("appId","alipay-app","sellerId","seller","privateKey",privateKey,"publicKey",publicKey,"sandboxPublicKey",publicKey,"notifyUrl","https://api.example/alipay","sandboxPrivateKey",privateKey,"testMode",true);
  var order=new PaymentGateways.Order(id,UUID.randomUUID(),"payer@example.test","Top-up","PLAN",1000,500,Instant.now(),true,config,Map.of("type","page"),"https://app.example/success","https://app.example/cancel");
  final String[] response={null};var gateway=new AlipayPayments((method,url,headers,body)->{assertEquals("POST",method);var fields=PaymentGateways.parseForm(body);assertEquals("alipay.trade.query",fields.get("method"));assertEquals(PaymentGateways.compactOrderId(id),PaymentGateways.JSON.readTree(fields.get("biz_content")).path("out_trade_no").asText());return new PaymentGateways.Reply(200,response[0],Map.of());});
  String compact=PaymentGateways.compactOrderId(id);
  String content="{\"code\":\"10000\",\"out_trade_no\":\""+compact+"\",\"trade_no\":\"trade-1\",\"trade_status\":\"TRADE_SUCCESS\",\"total_amount\":\"10.00\"}";
  response[0]="{\"alipay_trade_query_response\":"+content+",\"sign\":\""+PaymentGateways.rsaSign(content,privateKey)+"\"}";assertEquals(content,PaymentGateways.rawJsonValue(response[0],"alipay_trade_query_response"));
  assertTrue(gateway.query(order).paid());
  String wrongOrder=content.replace(compact,PaymentGateways.compactOrderId(UUID.randomUUID()));
  response[0]="{\"alipay_trade_query_response\":"+wrongOrder+",\"sign\":\""+PaymentGateways.rsaSign(wrongOrder,privateKey)+"\"}";
  assertThrows(IllegalStateException.class,()->gateway.query(order));
  String wrongAmount=content.replace("10.00","99.00");
  response[0]="{\"alipay_trade_query_response\":"+wrongAmount+",\"sign\":\""+PaymentGateways.rsaSign(wrongAmount,privateKey)+"\"}";
  assertThrows(IllegalStateException.class,()->gateway.query(order));
  response[0]="{\"alipay_trade_query_response\":"+content+",\"sign\":\"forged\"}";
  assertThrows(ResponseStatusException.class,()->gateway.query(order));
 }
 @Test void wechatQueryVerifiesSignedOrderAndPaymentAmount()throws Exception{
  var pair=keys();String privateKey=java.util.Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),publicKey=java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());UUID id=UUID.randomUUID();
  Map<String,Object> config=Map.of("appId","app","merchantId","merchant","privateKey",privateKey,"serialNumber","merchant-cert-serial","publicKeyId","wechat-public-key-id","publicKey",publicKey,"apiV3Key","0123456789abcdef0123456789abcdef","testMode",false);
  final PaymentGateways.Reply[] reply={null};var gateway=new WechatPayments((method,url,headers,body)->{assertEquals("GET",method);assertTrue(url.contains("/v3/pay/transactions/out-trade-no/"+PaymentGateways.compactOrderId(id)));assertTrue(url.endsWith("mchid=merchant"));return reply[0];});
  var order=new PaymentGateways.Order(id,UUID.randomUUID(),"payer@example.test","Top-up","PLAN",1000,500,Instant.now(),false,config,Map.of("type","native"),"https://app.example/success","https://app.example/cancel");
  String transaction="{\"appid\":\"app\",\"mchid\":\"merchant\",\"out_trade_no\":\""+PaymentGateways.compactOrderId(id)+"\",\"transaction_id\":\"wx-trade\",\"trade_state\":\"SUCCESS\",\"amount\":{\"total\":1000,\"currency\":\"CNY\"}}";
  reply[0]=signedWechatReply(transaction,privateKey);
  assertTrue(gateway.query(order).paid());
  String wrongAmount=transaction.replace("1000","900");reply[0]=signedWechatReply(wrongAmount,privateKey);
  assertThrows(ResponseStatusException.class,()->gateway.query(order));
 }
 private static PaymentGateways.Reply signedWechatReply(String body,String privateKey)throws Exception{
  String timestamp=Long.toString(Instant.now().getEpochSecond()),nonce="query-response-nonce";
  String signature=PaymentGateways.rsaSign(timestamp+"\n"+nonce+"\n"+body+"\n",privateKey);
  return new PaymentGateways.Reply(200,body,Map.of("Wechatpay-Timestamp",List.of(timestamp),"Wechatpay-Nonce",List.of(nonce),"Wechatpay-Signature",List.of(signature),"Wechatpay-Serial",List.of("wechat-public-key-id")));
 }
 @Test void h5AcceptsOnlyPublicIpLiterals(){
  assertTrue(WechatPayments.publicClientIp("8.8.8.8"));assertTrue(WechatPayments.publicClientIp("2001:4860:4860::8888"));
  for(String ip:java.util.List.of("127.0.0.1","10.0.0.2","192.168.1.5","::1","fe80::1","example.com","100.64.1.2","198.51.100.4"))assertFalse(WechatPayments.publicClientIp(ip),ip);
 }
 private static KeyPair keys()throws Exception{var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);return generator.generateKeyPair();}

}
