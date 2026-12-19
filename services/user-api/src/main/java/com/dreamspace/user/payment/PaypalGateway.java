package com.dreamspace.user.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static com.dreamspace.shared.payment.PaymentConfiguration.*;
import static com.dreamspace.user.payment.PaymentGateways.*;

/** Orders v2. Every URL is either a fixed API endpoint or a checked PayPal approval URL. */
final class PaypalGateway {
  private final Transport transport;
  private final Map<String,Token> tokens=new LinkedHashMap<>();
  private record Token(String value,Instant expires){}
  record Capture(String id,String status){}
  record Remote(String id,String status,String approval,Capture capture){}
  static final class ApiFailure extends Exception {
    final String code;
    ApiFailure(String code){super("PayPal request failed");this.code=code;}
  }
  PaypalGateway(){this(new Network());}
  PaypalGateway(Transport transport){this.transport=transport;}
  private String base(Order o){return o.test()?"https://api-m.sandbox.paypal.com":"https://api-m.paypal.com";}
  private String cacheKey(Order o)throws Exception{return digest("SHA-256",base(o)+":"+selected(o.config(),"clientId")+":"+selected(o.config(),"clientSecret"));}
  private synchronized String token(Order o,boolean refresh)throws Exception {
    String key=cacheKey(o);Token saved=tokens.get(key);
    if(!refresh&&saved!=null&&saved.expires.isAfter(Instant.now().plusSeconds(30)))return saved.value;
    String basic=Base64.getEncoder().encodeToString((selected(o.config(),"clientId")+":"+selected(o.config(),"clientSecret")).getBytes(StandardCharsets.UTF_8));
    Reply response=transport.send("POST",base(o)+"/v1/oauth2/token",Map.of("Authorization","Basic "+basic,"Content-Type","application/x-www-form-urlencoded"),"grant_type=client_credentials");
    if(response.status()/100!=2)throw new ApiFailure("AUTHENTICATION_FAILED");
    JsonNode data=JSON.readTree(response.body());String value=data.path("access_token").asText();long seconds=data.path("expires_in").asLong();
    require(!value.isBlank()&&seconds>0&&data.path("token_type").asText().equalsIgnoreCase("Bearer"));
    if(tokens.size()>=128)tokens.clear();tokens.put(key,new Token(value,Instant.now().plusSeconds(Math.min(seconds,86400))));return value;
  }
  private JsonNode call(Order o,String method,String path,Object body,String requestId)throws Exception {
    for(int attempt=0;attempt<2;attempt++) {
      var headers=new HashMap<String,String>();headers.put("Authorization","Bearer "+token(o,attempt==1));headers.put("Content-Type","application/json");headers.put("Prefer","return=representation");if(requestId!=null)headers.put("PayPal-Request-Id",requestId);
      Reply response=transport.send(method,base(o)+path,headers,body==null?null:write(body));
      if(response.status()==401&&attempt==0)continue;
      JsonNode data=JSON.readTree(response.body());
      if(response.status()/100!=2) {
        String code=data.path("details").path(0).path("issue").asText(data.path("name").asText("UPSTREAM_ERROR"));
        // Only store our allowlisted classifications, never upstream messages or payer information.
        if(!Set.of("INSTRUMENT_DECLINED","ORDER_ALREADY_CAPTURED","ORDER_NOT_APPROVED","CURRENCY_NOT_SUPPORTED","PAYEE_ACCOUNT_RESTRICTED","NOT_AUTHORIZED","RESOURCE_NOT_FOUND").contains(code))code="UPSTREAM_ERROR";
        throw new ApiFailure(code);
      }
      return data;
    }
    throw new ApiFailure("AUTHENTICATION_FAILED");
  }
  Remote create(Order o,UUID requestId)throws Exception {
    var unit=Map.of("reference_id","default","custom_id",o.id().toString(),"invoice_id",o.id().toString(),"description",o.name(),"amount",Map.of("currency_code","CNY","value",money(o.amount())),"payee",Map.of("merchant_id",selected(o.config(),"merchantId")));
    var experience=Map.of("shipping_preference","NO_SHIPPING","user_action","PAY_NOW","return_url",o.success()+"&paypal_return=1","cancel_url",o.cancel()+"&paypal_cancel=1");
    return inspect(o,call(o,"POST","/v2/checkout/orders",Map.of("intent","CAPTURE","purchase_units",List.of(unit),"payment_source",Map.of("paypal",Map.of("experience_context",experience))),requestId.toString()),null);
  }
  Remote get(Order o,String id)throws Exception{return inspect(o,call(o,"GET","/v2/checkout/orders/"+identifier(id),null,null),id);}
  Remote capture(Order o,String id,UUID requestId)throws Exception {
    JsonNode result=call(o,"POST","/v2/checkout/orders/"+identifier(id)+"/capture",Map.of(),requestId.toString());
    require(result.path("id").asText().equals(id));
    // Capture representations can omit purchase-unit request fields. Read the canonical
    // order rather than treating an incomplete capture response as proof of settlement.
    return get(o,id);
  }
  Remote inspect(Order o,JsonNode data,String expected) {
    String id=identifier(data.path("id").asText());require(expected==null||id.equals(expected));require(data.path("intent").asText().equals("CAPTURE"));
    JsonNode units=data.path("purchase_units");require(units.isArray()&&units.size()==1);JsonNode unit=units.get(0);
    require(unit.path("custom_id").asText().equals(o.id().toString()));checkAmount(o,unit.path("amount"));
    require(unit.path("payee").path("merchant_id").asText().equals(selected(o.config(),"merchantId")));
    Capture capture=null;JsonNode captures=unit.path("payments").path("captures");
    if(captures.isArray()&&!captures.isEmpty()) {
      // This integration accepts a single full capture, never partial or multiple captures.
      require(captures.size()==1);JsonNode c=captures.get(0);checkAmount(o,c.path("amount"));
      if(c.has("payee"))require(c.path("payee").path("merchant_id").asText().equals(selected(o.config(),"merchantId")));
      require(c.path("final_capture").isBoolean()&&c.path("final_capture").asBoolean());capture=new Capture(identifier(c.path("id").asText()),c.path("status").asText());
    }
    String approval="";for(JsonNode link:data.path("links"))if(Set.of("approve","payer-action").contains(link.path("rel").asText())){approval=approvalUrl(o,link.path("href").asText(),id);break;}
    return new Remote(id,data.path("status").asText(),approval,capture);
  }
  void checkAmount(Order o,JsonNode amount){require(amount.path("currency_code").asText().equals("CNY")&&minor(amount.path("value").asText())==o.amount());}
  static String identifier(String value){require(value!=null&&value.matches("[A-Za-z0-9_-]{1,64}"));return value;}
  static String approvalUrl(Order o,String value,String id) {
    try {
      URI u=URI.create(value);require("https".equals(u.getScheme())&&u.getUserInfo()==null&&u.getPort()==-1&&u.getFragment()==null);
      require((o.test()?Set.of("www.sandbox.paypal.com","sandbox.paypal.com"):Set.of("www.paypal.com","paypal.com")).contains(u.getHost()));
      require(value.length()<=2000&&parseForm(Objects.toString(u.getRawQuery(),"")).getOrDefault("token","").equals(id));return value;
    }catch(IllegalArgumentException e){throw bad("PayPal 批准地址无效");}
  }
  JsonNode verify(Order o,String raw,Map<String,String> headers)throws Exception {
    var fields=new LinkedHashMap<String,Object>();
    for(var pair:Map.of("transmission_id","paypal-transmission-id","transmission_time","paypal-transmission-time","cert_url","paypal-cert-url","auth_algo","paypal-auth-algo","transmission_sig","paypal-transmission-sig").entrySet()) {
      String value=headers.get(pair.getValue());if(value==null||value.isBlank()||value.length()>4096)throw unauthorized();fields.put(pair.getKey(),value);
    }
    URI certificate;try{certificate=URI.create((String)fields.get("cert_url"));}catch(Exception e){throw unauthorized();}
    String host=o.test()?"api.sandbox.paypal.com":"api.paypal.com",modern=o.test()?"api-m.sandbox.paypal.com":"api-m.paypal.com";
    if(!"https".equals(certificate.getScheme())||certificate.getUserInfo()!=null||certificate.getPort()!=-1||!Set.of(host,modern).contains(certificate.getHost())||!certificate.getPath().startsWith("/v1/notifications/certs/"))throw unauthorized();
    JsonNode event=JSON.readTree(raw);fields.put("webhook_id",selected(o.config(),"webhookId"));fields.put("webhook_event",event);
    if(!call(o,"POST","/v1/notifications/verify-webhook-signature",fields,null).path("verification_status").asText().equals("SUCCESS"))throw unauthorized();
    return event;
  }
  static String message(Exception failure) {
    if(failure instanceof ApiFailure f)return switch(f.code){
      case "AUTHENTICATION_FAILED","NOT_AUTHORIZED"->"PayPal 商户认证失败，请联系管理员检查对应环境配置。";
      case "CURRENCY_NOT_SUPPORTED"->"PayPal 商户暂不支持人民币收款，请选择其他支付方式。";
      case "INSTRUMENT_DECLINED"->"PayPal 付款方式被拒绝，请在原订单重新选择付款方式。";
      default->"PayPal 暂未确认付款结果，请重新查询原订单，勿重复付款。";
    };
    return "PayPal 暂未确认付款结果，请重新查询原订单，勿重复付款。";
  }
  static ResponseStatusException unavailable(Exception failure){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,message(failure));}
}
