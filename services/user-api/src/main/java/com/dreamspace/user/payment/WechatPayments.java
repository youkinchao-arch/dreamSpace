package com.dreamspace.user.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.dreamspace.shared.payment.PaymentConfiguration;
import java.nio.charset.StandardCharsets;
import java.net.InetAddress;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import static com.dreamspace.user.payment.PaymentGateways.*;
import static com.dreamspace.shared.payment.PaymentConfiguration.*;

/** WeChat Pay API v3 Native/H5, notification verification and order query. */
final class WechatPayments {
  private final Transport transport;
  WechatPayments(Transport transport) { this.transport = transport; }
  Checkout create(Order o) throws Exception {
    Map<String,Object> body=new LinkedHashMap<>();body.put("appid",text(o.config(),"appId"));body.put("mchid",text(o.config(),"merchantId"));body.put("description",o.name());body.put("out_trade_no",PaymentGateways.compactOrderId(o.id()));body.put("notify_url",text(o.config(),"notifyUrl"));
    body.put("amount",Map.of("total",o.amount(),"currency","CNY"));
    String method=text(o.method(),"type"),path;
    if(method.equals("native")) path="/v3/pay/transactions/native";
    else if(method.equals("h5")) {
      String ip=o.payerIp();if(!publicClientIp(ip))throw new IllegalArgumentException("微信 H5 支付需要可信的公网客户端 IP；请确认反向代理已安全传递客户端地址");
      body.put("scene_info",Map.of("payer_client_ip",ip,"h5_info",Map.of("type","Wap","app_name",fallback(text(o.config(),"h5Name"),o.name()),"app_url","https://"+text(o.config(),"h5Domain"))));path="/v3/pay/transactions/h5";
    } else throw new IllegalArgumentException("Unsupported WeChat method");
    String json=PaymentGateways.write(body);String response=send("POST",path,json,o.config());JsonNode root=JSON.readTree(response);
    if(method.equals("native")) {String code=root.path("code_url").asText();if(!code.startsWith("weixin://"))throw new IllegalStateException("Invalid WeChat QR payload");return new Checkout(null,null,Map.of("type","qr","payload",code,"expiresAt",Instant.now().plus(Duration.ofHours(2)).toString()));}
    String url=root.path("h5_url").asText();PaymentConfiguration.url(url);return new Checkout(null,null,Map.of("type","redirect","url",url));
  }
  Notice query(Order o) throws Exception {
    String path="/v3/pay/transactions/out-trade-no/"+encode(PaymentGateways.compactOrderId(o.id()))+"?mchid="+encode(text(o.config(),"merchantId"));JsonNode root=JSON.readTree(send("GET",path,"",o.config()));
    if(!text(o.config(),"appId").equals(root.path("appid").asText())||!text(o.config(),"merchantId").equals(root.path("mchid").asText())||!PaymentGateways.compactOrderId(o.id()).equals(root.path("out_trade_no").asText()))throw PaymentGateways.unauthorized();
    long amount=root.path("amount").path("total").asLong(-1);String currency=root.path("amount").path("currency").asText();
    if(amount!=o.amount()||!"CNY".equals(currency))throw PaymentGateways.unauthorized();
    String state=root.path("trade_state").asText(),trade=root.path("transaction_id").asText();boolean paid=state.equals("SUCCESS"),failed=Set.of("CLOSED","REVOKED","PAYERROR").contains(state);
    return new Notice(o.id(),"query:"+state+":"+fallback(trade,o.id().toString()),"TRANSACTION_QUERY",fallback(trade,o.id().toString()),amount,currency,paid,failed,"success","");
  }
  Notice notification(String raw,Map<String,String> headers,Order o) throws Exception {
    String timestamp=headers.get("Wechatpay-Timestamp"),nonce=headers.get("Wechatpay-Nonce"),signature=headers.get("Wechatpay-Signature"),serial=headers.get("Wechatpay-Serial");
    if(timestamp==null||nonce==null||signature==null||!text(o.config(),"publicKeyId").equals(serial))throw PaymentGateways.unauthorized();long seconds;try{seconds=Long.parseLong(timestamp);}catch(NumberFormatException e){throw PaymentGateways.unauthorized();}if(Math.abs(Instant.now().getEpochSecond()-seconds)>300)throw PaymentGateways.unauthorized();
    PaymentGateways.rsaVerify(timestamp+"\n"+nonce+"\n"+raw+"\n",signature,selected(o.config(),"publicKey"));JsonNode root=JSON.readTree(raw),resource=root.path("resource");if(!"AEAD_AES_256_GCM".equals(resource.path("algorithm").asText()))throw PaymentGateways.unauthorized();
    byte[] key=text(o.config(),"apiV3Key").getBytes(StandardCharsets.UTF_8);if(key.length!=32)throw PaymentGateways.unauthorized();byte[] packed=Base64.getDecoder().decode(resource.path("ciphertext").asText());if(packed.length<16)throw PaymentGateways.unauthorized();byte[] ciphertext=Arrays.copyOf(packed,packed.length-16),tag=Arrays.copyOfRange(packed,packed.length-16,packed.length);byte[] combined=Arrays.copyOf(ciphertext,packed.length);System.arraycopy(tag,0,combined,ciphertext.length,tag.length);
    Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,resource.path("nonce").asText().getBytes(StandardCharsets.UTF_8)));String aad=resource.path("associated_data").asText();if(!aad.isEmpty())cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));JsonNode data=JSON.readTree(cipher.doFinal(combined));
    if(!PaymentGateways.compactOrderId(o.id()).equals(data.path("out_trade_no").asText())||!text(o.config(),"merchantId").equals(data.path("mchid").asText())||!text(o.config(),"appId").equals(data.path("appid").asText()))throw PaymentGateways.unauthorized();
    String state=data.path("trade_state").asText(),trade=data.path("transaction_id").asText();boolean paid=state.equals("SUCCESS"),failed=Set.of("CLOSED","REVOKED","PAYERROR").contains(state);return new Notice(o.id(),root.path("id").asText(),root.path("event_type").asText(),trade,data.path("amount").path("total").asLong(-1),data.path("amount").path("currency").asText(),paid,failed,"{\"code\":\"SUCCESS\",\"message\":\"成功\"}","");
  }
  private String send(String method,String path,String body,Map<String,Object> c)throws Exception {
    String timestamp=Long.toString(Instant.now().getEpochSecond()),nonce=UUID.randomUUID().toString().replace("-","");String canonical=method+"\n"+path+"\n"+timestamp+"\n"+nonce+"\n"+body+"\n";String sig=PaymentGateways.rsaSign(canonical,selected(c,"privateKey"));String auth="WECHATPAY2-SHA256-RSA2048 mchid=\""+text(c,"merchantId")+"\",nonce_str=\""+nonce+"\",timestamp=\""+timestamp+"\",serial_no=\""+text(c,"serialNumber")+"\",signature=\""+sig+"\"";
    Reply reply=transport.send(method,"https://api.mch.weixin.qq.com"+path,Map.of("Authorization",auth,"Accept","application/json","Content-Type","application/json"),body);
    if(reply.status()/100!=2)throw new IllegalStateException("WeChat API returned HTTP "+reply.status());
    String responseTimestamp=reply.header("Wechatpay-Timestamp"),responseNonce=reply.header("Wechatpay-Nonce"),responseSignature=reply.header("Wechatpay-Signature"),responseSerial=reply.header("Wechatpay-Serial");
    long responseSeconds;try{responseSeconds=Long.parseLong(responseTimestamp);}catch(Exception e){throw PaymentGateways.unauthorized();}
    if(responseNonce.isBlank()||Math.abs(Instant.now().getEpochSecond()-responseSeconds)>300||!text(c,"publicKeyId").equals(responseSerial))throw PaymentGateways.unauthorized();
    PaymentGateways.rsaVerify(responseTimestamp+"\n"+responseNonce+"\n"+reply.body()+"\n",responseSignature,selected(c,"publicKey"));
    return reply.body();
  }
  static boolean publicClientIp(String value){
    if(value==null||value.isBlank()||!value.matches("[0-9a-fA-F:.]+"))return false;
    try {
      byte[] bytes=InetAddress.getByName(value).getAddress();InetAddress ip=InetAddress.getByAddress(bytes);
      if(ip.isAnyLocalAddress()||ip.isLoopbackAddress()||ip.isLinkLocalAddress()||ip.isSiteLocalAddress()||ip.isMulticastAddress())return false;
      if(bytes.length==4){int a=bytes[0]&255,b=bytes[1]&255;int c=bytes[2]&255;if(a==0||a>=224||(a==100&&b>=64&&b<=127)||(a==192&&b==0&&c<=2)||(a==198&&(b==18||b==19||b==51&&c==100))||(a==203&&b==0&&c==113))return false;}
      else if((bytes[0]&0xfe)==0xfc||(bytes[0]&255)==0x20&&(bytes[1]&255)==0x01&&(bytes[2]&255)==0x0d&&(bytes[3]&255)==0xb8)return false;
      return true;
    }catch(Exception invalid){return false;}
  }
  private static String encode(String value){return java.net.URLEncoder.encode(value,StandardCharsets.UTF_8);}
}
