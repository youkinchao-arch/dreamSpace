package com.dreamspace.user.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.dreamspace.shared.payment.PaymentConfiguration;
import java.time.*;
import java.util.*;
import static com.dreamspace.shared.payment.PaymentConfiguration.*;
import static com.dreamspace.user.payment.PaymentGateways.*;

/** Alipay RSA2 page-pay, WAP-pay, notification verification and query. */
final class AlipayPayments {
  private final Transport transport;
  AlipayPayments(Transport transport){this.transport=transport;}
  Checkout create(Order o)throws Exception {
    boolean wap=text(o.method(),"type").equals("wap");String api=text(o.config(),"gatewayUrl");if(api.isBlank())api=o.test()?"https://openapi-sandbox.dl.alipaydev.com/gateway.do":"https://openapi.alipay.com/gateway.do";PaymentConfiguration.url(api);
    Map<String,Object> biz=new LinkedHashMap<>();biz.put("out_trade_no",PaymentGateways.compactOrderId(o.id()));biz.put("total_amount",PaymentGateways.money(o.amount()));biz.put("subject",o.name().length()>128?o.name().substring(0,128):o.name());biz.put("product_code",wap?"QUICK_WAP_WAY":"FAST_INSTANT_TRADE_PAY");
    Map<String,String> form=new TreeMap<>();form.put("app_id",selected(o.config(),"appId"));form.put("method",wap?"alipay.trade.wap.pay":"alipay.trade.page.pay");form.put("charset","utf-8");form.put("sign_type","RSA2");form.put("timestamp",LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));form.put("version","1.0");form.put("notify_url",text(o.config(),"notifyUrl"));form.put("return_url",o.success());form.put("biz_content",PaymentGateways.write(biz));form.put("sign",PaymentGateways.rsaSign(PaymentGateways.canonical(form),selected(o.config(),"privateKey")));
    return new Checkout(null,null,Map.of("type","form-post","url",api,"fields",form));
  }
  Notice notification(String raw,Order o)throws Exception {
    Map<String,String> p=new TreeMap<>(PaymentGateways.parseForm(raw));String signature=p.remove("sign"),type=p.remove("sign_type");if(!"RSA2".equals(type))throw PaymentGateways.unauthorized();PaymentGateways.rsaVerify(PaymentGateways.canonical(p),signature,selected(o.config(),"publicKey"));
    if(!selected(o.config(),"appId").equals(p.get("app_id"))||!selected(o.config(),"sellerId").equals(p.get("seller_id"))||!PaymentGateways.compactOrderId(o.id()).equals(p.get("out_trade_no")))throw PaymentGateways.unauthorized();String state=p.getOrDefault("trade_status","");boolean paid=Set.of("TRADE_SUCCESS","TRADE_FINISHED").contains(state),failed=state.equals("TRADE_CLOSED");String trade=p.getOrDefault("trade_no","");return new Notice(o.id(),trade+":"+state,"ALIPAY_TRADE",trade,PaymentGateways.minor(p.getOrDefault("total_amount","-1")),"CNY",paid,failed,"success","");
  }
  Notice query(Order o)throws Exception {
    Map<String,Object> biz=Map.of("out_trade_no",PaymentGateways.compactOrderId(o.id()));Map<String,String> p=new TreeMap<>();p.put("app_id",selected(o.config(),"appId"));p.put("method","alipay.trade.query");p.put("charset","utf-8");p.put("sign_type","RSA2");p.put("timestamp",LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));p.put("version","1.0");p.put("biz_content",PaymentGateways.write(biz));p.put("sign",PaymentGateways.rsaSign(PaymentGateways.canonical(p),selected(o.config(),"privateKey")));
    String gateway=text(o.config(),"gatewayUrl");if(gateway.isBlank())gateway=o.test()?"https://openapi-sandbox.dl.alipaydev.com/gateway.do":"https://openapi.alipay.com/gateway.do";Reply reply=transport.send("POST",gateway,Map.of("Content-Type","application/x-www-form-urlencoded"),PaymentGateways.form(p));if(reply.status()/100!=2)throw new IllegalStateException("Alipay query failed");JsonNode envelope=JSON.readTree(reply.body());
    String signedContent=PaymentGateways.rawJsonValue(reply.body(),"alipay_trade_query_response");
    PaymentGateways.rsaVerify(signedContent,envelope.path("sign").asText(),selected(o.config(),"publicKey"));
    JsonNode root=envelope.path("alipay_trade_query_response");
    long amount=PaymentGateways.minor(root.path("total_amount").asText("-1"));
    String currency=root.path("trans_currency").asText("CNY");
    if(!"10000".equals(root.path("code").asText())||!PaymentGateways.compactOrderId(o.id()).equals(root.path("out_trade_no").asText())||amount!=o.amount()||!"CNY".equalsIgnoreCase(currency))throw new IllegalStateException("Alipay query response did not match the order");
    String state=root.path("trade_status").asText(),trade=root.path("trade_no").asText();
    return new Notice(o.id(),"query:"+state+":"+fallback(trade,o.id().toString()),"ALIPAY_QUERY",fallback(trade,o.id().toString()),amount,"CNY",Set.of("TRADE_SUCCESS","TRADE_FINISHED").contains(state),state.equals("TRADE_CLOSED"),"success","");
  }
}
