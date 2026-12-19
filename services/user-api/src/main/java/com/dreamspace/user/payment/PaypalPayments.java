package com.dreamspace.user.payment;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static com.dreamspace.shared.payment.PaymentConfiguration.text;
import static com.dreamspace.user.payment.PaymentGateways.*;

/** Durable leases keep network calls outside ledger transactions and survive process exits. */
final class PaypalPayments {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final PaypalGateway gateway;
  private final Function<Map<String,Object>,Order> snapshot;
  private final Consumer<Map<String,Object>> credit;
  PaypalPayments(JdbcTemplate jdbc,TransactionTemplate tx,PaypalGateway gateway,Function<Map<String,Object>,Order> snapshot,Consumer<Map<String,Object>> credit){this.jdbc=jdbc;this.tx=tx;this.gateway=gateway;this.snapshot=snapshot;this.credit=credit;}
  private Map<String,Object> row(UUID id){var rows=jdbc.queryForList("select * from payment_orders where id=? and provider='paypal'",id);if(rows.isEmpty())throw bad("PayPal 订单不存在");return rows.getFirst();}
  private void ensure(UUID id){jdbc.update("insert into paypal_payment_operations(order_id,create_request_id,capture_request_id) values(?,?,?) on conflict do nothing",id,id,UUID.nameUUIDFromBytes(("paypal:capture:"+id).getBytes(StandardCharsets.UTF_8)));}
  private Map<String,Object> locked(UUID id){var order=jdbc.queryForMap("select * from payment_orders where id=? and provider='paypal' for update",id);ensure(id);return order;}
  private boolean young(Object time,Duration age){return time instanceof Timestamp value&&value.toInstant().isAfter(Instant.now().minus(age));}
  private boolean terminal(Map<String,Object> order){return Set.of("credited","refunded","refund_requested","refund_failed").contains(text(order,"status"));}
  void checkout(UUID id) {
    UUID lease=UUID.randomUUID();Map<String,Object> order=tx.execute(status->{
      var current=locked(id);if(terminal(current))return null;
      if(!text(current,"provider_order_id").isBlank()) {
        if(!young(current.get("created_at"),Duration.ofHours(3))){jdbc.update("update payment_orders set checkout_url=null where id=?",id);jdbc.update("update paypal_payment_operations set state=case when state='awaiting_approval' then 'expired' else state end where order_id=?",id);}
        return null;
      }
      var op=jdbc.queryForMap("select * from paypal_payment_operations where order_id=? for update",id);
      if(op.get("lease")!=null&&young(op.get("lease_started_at"),Duration.ofMinutes(3)))return null;
      if(!young(current.get("created_at"),Duration.ofHours(3))) {
        jdbc.update("update paypal_payment_operations set state='needs_attention',next_attempt_at=null,last_error='CREATE_WINDOW_EXPIRED' where order_id=?",id);
        jdbc.update("update payment_orders set checkout_uncertain=true,failure_reason='PayPal 下单安全时限已过，请联系管理员核对原订单' where id=?",id);return null;
      }
      jdbc.update("update paypal_payment_operations set lease=?,lease_started_at=now(),create_first_at=coalesce(create_first_at,now()),state='creating',updated_at=now() where order_id=?",lease,id);
      jdbc.update("update payment_orders set checkout_uncertain=true where id=?",id);return current;
    });
    if(order==null)return;
    try {var remote=gateway.create(snapshot.apply(order),id);apply(id,remote,lease);}
    catch(Exception failure){failure(id,lease,failure,false);throw PaypalGateway.unavailable(failure);}
  }
  void confirm(UUID user,UUID id,String token) {
    var order=row(id);if(!user.equals(order.get("user_id")))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"订单不存在");
    if(token!=null&&(!token.equals(text(order,"provider_order_id"))||token.isBlank()))throw bad("PayPal 返回订单与本地订单不匹配");
    if(text(order,"provider_order_id").isBlank()){checkout(id);return;}
    var op=jdbc.queryForMap("select * from paypal_payment_operations where order_id=?",id);
    if("INSTRUMENT_DECLINED".equals(op.get("last_error"))&&token==null)return;
    sync(id);
  }
  private record Attempt(Map<String,Object> order,Map<String,Object> operation,UUID lease){}
  private Attempt claim(UUID id){return tx.execute(status->{
    var order=locked(id);if(terminal(order)||text(order,"provider_order_id").isBlank())return null;
    var op=jdbc.queryForMap("select * from paypal_payment_operations where order_id=? for update",id);
    if("REVERSAL_REPORTED".equals(op.get("last_error")))return null;
    if(op.get("lease")!=null&&young(op.get("lease_started_at"),Duration.ofMinutes(3)))return null;
    UUID lease=UUID.randomUUID();jdbc.update("update paypal_payment_operations set lease=?,lease_started_at=now(),attempts=attempts+1,updated_at=now() where order_id=?",lease,id);return new Attempt(order,op,lease);
  });}
  private void sync(UUID id) {
    Attempt attempt=claim(id);if(attempt==null)return;UUID lease=attempt.lease;
    try {
      Order order=snapshot.apply(attempt.order);String remoteId=text(attempt.order,"provider_order_id");
      PaypalGateway.Remote remote=gateway.get(order,remoteId);
      if(remote.capture()==null&&remote.status().equals("APPROVED")) {
        boolean permitted=tx.execute(status->{
          var current=locked(id);var op=jdbc.queryForMap("select * from paypal_payment_operations where order_id=? for update",id);
          if(terminal(current)||!lease.equals(op.get("lease")))return false;
          if(!young(current.get("created_at"),Duration.ofHours(3))||(op.get("capture_first_at")!=null&&!young(op.get("capture_first_at"),Duration.ofHours(5)))) {
            jdbc.update("update paypal_payment_operations set state='needs_attention',next_attempt_at=null,lease=null,last_error='CAPTURE_WINDOW_EXPIRED' where order_id=?",id);
            jdbc.update("update payment_orders set checkout_uncertain=true,checkout_url=null,failure_reason='PayPal 确认时限已过，请联系管理员核对付款结果' where id=?",id);return false;
          }
          jdbc.update("update paypal_payment_operations set approved=true,capture_first_at=coalesce(capture_first_at,now()),state='confirming',next_attempt_at=now()+interval '3 minutes' where order_id=?",id);
          jdbc.update("update payment_orders set checkout_uncertain=true,checkout_url=null where id=?",id);return true;
        });
        if(!permitted)return;
        try {remote=gateway.capture(order,remoteId,(UUID)attempt.operation.get("capture_request_id"));}
        catch(PaypalGateway.ApiFailure e){if(e.code.equals("ORDER_ALREADY_CAPTURED"))remote=gateway.get(order,remoteId);else throw e;}
      }
      apply(id,remote,lease);
    }catch(Exception failure){failure(id,lease,failure,true);throw PaypalGateway.unavailable(failure);}
  }
  private void apply(UUID id,PaypalGateway.Remote remote,UUID lease){tx.executeWithoutResult(status->applyLocked(locked(id),remote,lease));}
  private void applyLocked(Map<String,Object> order,PaypalGateway.Remote remote,UUID lease) {
    UUID id=(UUID)order.get("id");var op=jdbc.queryForMap("select * from paypal_payment_operations where order_id=? for update",id);
    if(lease!=null&&!lease.equals(op.get("lease")))return;
    String saved=text(order,"provider_order_id");require(saved.isBlank()||saved.equals(remote.id()));
    if("REVERSAL_REPORTED".equals(op.get("last_error")))return;
    jdbc.update("update payment_orders set provider_order_id=?,updated_at=now() where id=?",remote.id(),id);
    if(terminal(order)){jdbc.update("update paypal_payment_operations set state='completed',lease=null,next_attempt_at=null,updated_at=now() where order_id=?",id);return;}
    if(lease==null&&op.get("lease")!=null&&young(op.get("lease_started_at"),Duration.ofMinutes(3))&&remote.capture()==null) {
      jdbc.update("update paypal_payment_operations set approved=approved or ?,next_attempt_at=coalesce(next_attempt_at,now()+interval '3 minutes'),updated_at=now() where order_id=?",remote.status().equals("APPROVED"),id);return;
    }
    var capture=remote.capture();String state="awaiting_approval",reason=null;boolean uncertain=false,again=false;
    if(capture!=null) {
      String reference=text(order,"settled_reference");require(reference.isBlank()||reference.equals(capture.id()));
      jdbc.update("update payment_orders set settled_reference=? where id=?",capture.id(),id);
      switch(capture.status()) {
        case "COMPLETED"->{
          jdbc.update("insert into payment_events(provider,event_id,order_id,event_type,payload,processed_at) values('paypal',?,?,'PAYPAL.CAPTURE.VERIFIED',?::jsonb,now()) on conflict(provider,event_id) do nothing","capture:"+capture.id(),id,write(Map.of("paypalOrderId",remote.id(),"captureId",capture.id(),"amountMinor",order.get("amount_minor"),"currency","CNY")));
          credit.accept(order);state="completed";
        }
        case "PENDING"->{state="pending";again=true;reason="PayPal 正在处理付款，请勿重复付款";}
        case "DECLINED","DENIED","FAILED"->{state="declined";reason="PayPal 未完成付款，请核对原订单";jdbc.update("update payment_orders set status='failed' where id=?",id);}
        case "REFUNDED","PARTIALLY_REFUNDED","REVERSED"->{state="needs_attention";reason="PayPal 交易发生退款或撤销，请联系管理员核对";uncertain=true;}
        default->{state="needs_attention";uncertain=true;reason="PayPal 付款状态待核对";}
      }
    }else if(remote.status().equals("APPROVED")||Boolean.TRUE.equals(op.get("approved"))){state="confirming";again=true;uncertain=true;}
    else if(!Set.of("CREATED","PAYER_ACTION_REQUIRED","SAVED").contains(remote.status())){state="needs_attention";uncertain=true;reason="PayPal 订单状态待核对";}
    else if(!young(order.get("created_at"),Duration.ofHours(3))){state="expired";reason="PayPal 订单支付时限已过，请先核对原订单";}
    String approval=state.equals("awaiting_approval")&&!remote.approval().isBlank()?remote.approval():null;
    jdbc.update("update payment_orders set checkout_url=?,checkout_uncertain=?,failure_reason=?,status=case when status='pending' then 'payment_processing' else status end,updated_at=now() where id=?",approval,uncertain,reason,id);
    boolean retry=again&&((Number)op.get("attempts")).intValue()<40&&young(order.get("created_at"),Duration.ofDays(3));
    jdbc.update("update paypal_payment_operations set state=?,approved=approved or ?,lease=null,last_error=null,next_attempt_at=case when ? then now()+make_interval(secs=>?) else null end,updated_at=now() where order_id=?",state,remote.status().equals("APPROVED"),retry,Math.min(600,30*(1+((Number)op.get("attempts")).intValue())),id);
  }
  private void failure(UUID id,UUID lease,Exception failure,boolean retry){
    if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
    tx.executeWithoutResult(status->{
      var order=locked(id);var op=jdbc.queryForMap("select * from paypal_payment_operations where order_id=? for update",id);if(!lease.equals(op.get("lease"))||terminal(order))return;
      String code=failure instanceof PaypalGateway.ApiFailure f?f.code:failure instanceof ResponseStatusException?"VALIDATION_FAILED":"RESULT_UNKNOWN";
      boolean declined=code.equals("INSTRUMENT_DECLINED"),again=retry&&!code.equals("VALIDATION_FAILED")&&((Number)op.get("attempts")).intValue()<40&&young(order.get("created_at"),Duration.ofDays(3));
      jdbc.update("update payment_orders set checkout_uncertain=?,failure_reason=?,updated_at=now() where id=?",!declined,PaypalGateway.message(failure),id);
      if(declined&&!text(order,"provider_order_id").isBlank()&&young(order.get("created_at"),Duration.ofHours(3))) {
        String url=(Boolean.TRUE.equals(order.get("test_mode"))?"https://www.sandbox.paypal.com":"https://www.paypal.com")+"/checkoutnow?token="+PaypalGateway.identifier(text(order,"provider_order_id"));
        jdbc.update("update payment_orders set checkout_url=? where id=?",url,id);
      }
      // A declined instrument requires a new approval, not an automatic capture retry.
      jdbc.update("update paypal_payment_operations set lease=null,state=?,last_error=?,next_attempt_at=case when ? then now()+make_interval(secs=>?) else null end,updated_at=now() where order_id=?",declined?"awaiting_approval":"needs_attention",code,again&&!declined,Math.min(600,30*(1+((Number)op.get("attempts")).intValue())),id);
    });
  }
  void recover(){
    for(UUID id:jdbc.queryForList("select order_id from paypal_payment_operations where next_attempt_at<=now() and (lease is null or lease_started_at<now()-interval '3 minutes') order by next_attempt_at limit 5",UUID.class)) {
      try{sync(id);}catch(Exception ignored){/* The order contains an allowlisted diagnostic; the durable job is rescheduled. */}
    }
  }
  void webhook(Map<String,String> headers,String raw) {
    if(raw==null||raw.getBytes(StandardCharsets.UTF_8).length>65536)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"支付回调过大");
    try {
      JsonNode event=JSON.readTree(raw),resource=event.path("resource");String type=event.path("event_type").asText(),eventId=event.path("id").asText();require(!eventId.isBlank()&&eventId.length()<=255&&!type.isBlank()&&type.length()<=128);
      String remoteId=type.startsWith("CHECKOUT.ORDER.")?resource.path("id").asText():resource.path("supplementary_data").path("related_ids").path("order_id").asText();
      List<Map<String,Object>> rows=remoteId.isBlank()?List.of():jdbc.queryForList("select * from payment_orders where provider='paypal' and provider_order_id=?",remoteId);
      if(rows.isEmpty()) {
        String custom=resource.path("custom_id").asText(resource.path("purchase_units").path(0).path("custom_id").asText());
        try{rows=jdbc.queryForList("select * from payment_orders where provider='paypal' and id=?",UUID.fromString(custom));}catch(IllegalArgumentException ignored){}
      }
      if(rows.isEmpty()&&Set.of("PAYMENT.CAPTURE.REFUNDED","PAYMENT.CAPTURE.REVERSED").contains(type)) {
        String capture=resource.path("supplementary_data").path("related_ids").path("capture_id").asText(resource.path("id").asText());rows=jdbc.queryForList("select * from payment_orders where provider='paypal' and settled_reference=?",capture);
      }
      if(rows.isEmpty())throw bad("PayPal 回调订单不存在");var order=rows.getFirst();UUID id=(UUID)order.get("id");Order config=snapshot.apply(order);
      gateway.verify(config,raw,headers);
      boolean relevant=Set.of("CHECKOUT.ORDER.APPROVED","PAYMENT.CAPTURE.COMPLETED","PAYMENT.CAPTURE.PENDING","PAYMENT.CAPTURE.DECLINED","PAYMENT.CAPTURE.REFUNDED","PAYMENT.CAPTURE.REVERSED").contains(type);
      boolean reversal=Set.of("PAYMENT.CAPTURE.REFUNDED","PAYMENT.CAPTURE.REVERSED").contains(type);
      String saved=text(order,"provider_order_id");if(remoteId.isBlank())remoteId=saved;require(!remoteId.isBlank()&&(saved.isBlank()||saved.equals(remoteId)));
      PaypalGateway.Remote remote=relevant?gateway.get(config,remoteId):null;
      if(relevant&&!reversal&&type.startsWith("PAYMENT.CAPTURE.")) {
        gateway.checkAmount(config,resource.path("amount"));require(remote.capture()!=null&&remote.capture().id().equals(resource.path("id").asText()));
        require(resource.path("payee").path("merchant_id").asText().equals(com.dreamspace.shared.payment.PaymentConfiguration.selected(config.config(),"merchantId")));
        if(type.equals("PAYMENT.CAPTURE.COMPLETED"))require(resource.path("status").asText().equals("COMPLETED"));
      }
      final String reference=remoteId;
      tx.executeWithoutResult(status->{
        var current=locked(id);var previous=jdbc.queryForList("select order_id from payment_events where provider='paypal' and event_id=?",eventId);
        if(!previous.isEmpty()){require(id.equals(previous.getFirst().get("order_id")));return;}
        jdbc.update("insert into payment_events(provider,event_id,order_id,event_type,payload,processed_at) values('paypal',?,?,?,?::jsonb,now())",eventId,id,type,write(Map.of("paypalOrderId",reference,"reviewRequired",reversal)));
        if(type.equals("CHECKOUT.ORDER.APPROVED"))jdbc.update("update paypal_payment_operations set approved=true where order_id=?",id);
        if(remote!=null&&!reversal)applyLocked(current,remote,null);
        if(reversal){
          jdbc.update("update paypal_payment_operations set state='needs_attention',last_error='REVERSAL_REPORTED',next_attempt_at=null,lease=null,updated_at=now() where order_id=?",id);
          jdbc.update("update payment_orders set failure_reason='PayPal 交易发生退款或撤销，请管理员核对；未自动调整点数',checkout_url=null,checkout_uncertain=case when status='credited' then false else true end,updated_at=now() where id=?",id);
        }
      });
    }catch(ResponseStatusException failure){throw failure;}
    catch(Exception failure){throw PaypalGateway.unavailable(failure);}
  }
}
