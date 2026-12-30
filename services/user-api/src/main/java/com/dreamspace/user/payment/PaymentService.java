package com.dreamspace.user.payment;

import com.dreamspace.shared.payment.PaymentConfiguration;
import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static com.dreamspace.shared.payment.PaymentConfiguration.*;

@Service
public class PaymentService {
  private static final String PUBLIC_COLUMNS="id,plan_version_id,status,provider,payment_method,amount_minor,currency,granted_points,checkout_url,checkout_action,created_at,paid_at,credited_at,failure_reason,checkout_uncertain,(select state from paypal_payment_operations pp where pp.order_id=payment_orders.id) paypal_state";
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  private final TransactionTemplate tx;
  private final PaymentGateways gateways;
  private final PaypalPayments paypal;
  private final String defaultSuccessUrl,defaultCancelUrl;

  @org.springframework.beans.factory.annotation.Autowired
  public PaymentService(JdbcTemplate jdbc,PlatformTransactionManager transactionManager,
      @Value("${dream-space.user.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.user.credential-encryption-key-previous:}") String previousKeys,
      @Value("${dream-space.user.payment-success-url:http://127.0.0.1:5173/#recharge/success}") String successUrl,
      @Value("${dream-space.user.payment-cancel-url:http://127.0.0.1:5173/#recharge/cancel}") String cancelUrl) {
    this(jdbc,transactionManager,new CredentialCipher(activeKey,previousKeys),successUrl,cancelUrl,new PaymentGateways());
  }
  PaymentService(JdbcTemplate jdbc,PlatformTransactionManager manager,CredentialCipher cipher,String success,String cancel,PaymentGateways gateways) {
    this(jdbc,manager,cipher,success,cancel,gateways,new PaypalGateway());
  }
  PaymentService(JdbcTemplate jdbc,PlatformTransactionManager manager,CredentialCipher cipher,String success,String cancel,PaymentGateways gateways,PaypalGateway paypalGateway) {
    this.jdbc=jdbc;this.tx=new TransactionTemplate(manager);this.cipher=cipher;this.defaultSuccessUrl=success;this.defaultCancelUrl=cancel;this.gateways=gateways;
    this.paypal=new PaypalPayments(jdbc,tx,paypalGateway,this::gatewayOrder,this::creditLocked);
  }
  public List<Map<String,Object>> plans(){return jdbc.queryForList("select pv.id version_id,p.code,p.name,pv.version,pv.price_cents,pv.grant_points,pv.expires_at from plan_versions pv join plans p on p.id=pv.plan_id where pv.status='published' order by pv.price_cents");}
  private record Settings(boolean enabled,Map<String,Map<String,Object>> configs,List<Map<String,Object>> methods,String success,String cancel){}
  private Settings settings(){
    var row=jdbc.queryForMap("select * from system_payment_settings where id=1");
    Map<String,Map<String,Object>> configs=read(row.get("gateway_configs"),new TypeReference<>(){});
    List<Map<String,Object>> methods=read(row.get("payment_methods"),new TypeReference<>(){});
    // Retain pre-migration Stripe configuration and pending orders until explicitly replaced.
    if(!configs.containsKey("stripe")) {
      var c=new LinkedHashMap<String,Object>();c.put("enabled",row.get("enabled"));c.put("testMode",row.get("test_mode"));
      String prefix=Boolean.TRUE.equals(row.get("test_mode"))?"sandbox":"";
      c.put(prefix.isEmpty()?"apiKey":"sandboxApiKey",Objects.toString(row.get("stripe_encrypted_secret"),""));c.put(prefix.isEmpty()?"webhookSecret":"sandboxWebhookSecret",Objects.toString(row.get("stripe_encrypted_webhook_secret"),""));configs.put("stripe",c);
      if(methods.isEmpty()&&"stripe".equals(row.get("provider")))for(String method:List.of("wechat","alipay","unionpay","visa","mastercard"))if(Boolean.TRUE.equals(row.get(method+"_enabled")))methods.add(new LinkedHashMap<>(Map.of("provider","stripe","type",method,"name",switch(method){case "wechat"->"微信支付";case "alipay"->"支付宝";case "unionpay"->"银联卡";default->method;},"minAmountMinor",0)));
    }
    return new Settings(Boolean.TRUE.equals(row.get("enabled")),configs,methods,PaymentGateways.fallback(text(row,"success_url"),defaultSuccessUrl),PaymentGateways.fallback(text(row,"cancel_url"),defaultCancelUrl));
  }
  private static final Set<String> EMAIL_PROVIDERS = Set.of("creem","waffo","waffo_pancake");

  public List<Map<String,Object>> methods(UUID user){
    Settings settings=settings();if(!settings.enabled)return List.of();var plans=plans();var result=new ArrayList<Map<String,Object>>();
    boolean hasEmail = Boolean.TRUE.equals(jdbc.queryForObject(
        "select email is not null and btrim(email) <> '' from users where id=?",Boolean.class,user));
    for(var method:settings.methods) {
      String provider=text(method,"provider");Map<String,Object> c=settings.configs.getOrDefault(provider,Map.of());if(!ready(provider,c))continue;
      var ids=plans.stream().filter(p->available(provider,c,method,p)).map(p->p.get("version_id")).toList();if(ids.isEmpty())continue;
      var item=new LinkedHashMap<>(method);item.put("id",provider+":"+text(method,"type"));item.put("planVersionIds",ids);
      item.put("requiresEmailLink",!hasEmail && EMAIL_PROVIDERS.contains(provider));
      result.add(item);
    }
    return result;
  }
  private boolean available(String provider,Map<String,Object> c,Map<String,Object> method,Map<String,Object> plan){
    long min=method.get("minAmountMinor") instanceof Number n?n.longValue():0;if(((Number)plan.get("price_cents")).longValue()<min)return false;
    if(provider.equals("wechat")&&text(method,"type").equals("h5")&&text(c,"h5Domain").isBlank())return false;
    return !Set.of("creem","waffo_pancake").contains(provider)||!product(c,text(plan,"code")).isBlank();
  }
  public Map<String,Object> create(UUID user,UUID planVersionId,String paymentMethod,String idempotencyKey){return create(user,planVersionId,paymentMethod,idempotencyKey,"");}
  public Map<String,Object> create(UUID user,UUID planVersionId,String paymentMethod,String idempotencyKey,String payerIp){
    if(planVersionId==null||paymentMethod==null||paymentMethod.isBlank()||idempotencyKey==null||idempotencyKey.isBlank()||idempotencyKey.length()>128)throw bad("充值订单参数无效");
    String key=idempotencyKey.trim();
    UUID id=tx.execute(status->{
      var existing=jdbc.queryForList("select * from payment_orders where user_id=? and idempotency_key=?",user,key);
      if(!existing.isEmpty()){checkRequest(existing.getFirst(),planVersionId,paymentMethod);return (UUID)existing.getFirst().get("id");}
      Settings settings=settings();if(!settings.enabled)throw unavailable("支付入口尚未启用");
      var selected=settings.methods.stream().filter(m->(text(m,"provider")+":"+text(m,"type")).equals(paymentMethod)||(!paymentMethod.contains(":")&&text(m,"type").equals(paymentMethod))).toList();
      if(selected.size()!=1)throw bad("请选择有效的支付方式");var method=selected.getFirst();String provider=text(method,"provider");var config=settings.configs.getOrDefault(provider,Map.of());if(!ready(provider,config))throw unavailable("支付通道尚未配置完整");
      var rows=jdbc.queryForList("select pv.id version_id,p.code,p.name,pv.price_cents,pv.grant_points,pv.status from plan_versions pv join plans p on p.id=pv.plan_id where pv.id=?",planVersionId);
      if(rows.isEmpty()||!"published".equals(rows.getFirst().get("status")))throw bad("套餐不可购买");var plan=rows.getFirst();if(!available(provider,config,method,plan))throw bad("该支付方式暂不支持所选套餐");
      String email=jdbc.queryForObject("select email from users where id=?",String.class,user);
      if (EMAIL_PROVIDERS.contains(provider) && (email==null || email.isBlank()))
        throw new ResponseStatusException(HttpStatus.CONFLICT,"此支付方式需要邮箱，请先在个人资料绑定邮箱或选择其他支付方式");
      // Validate credentials before persisting the immutable encrypted snapshot.
      try{PaymentConfiguration.decrypted(config,cipher);}catch(Exception e){throw unavailable("支付通道凭据不可用，请联系管理员");}
      var snapshot=new LinkedHashMap<String,Object>();snapshot.put("config",config);snapshot.put("method",method);snapshot.put("planName",plan.get("name"));snapshot.put("planCode",plan.get("code"));snapshot.put("successUrl",settings.success);snapshot.put("cancelUrl",settings.cancel);snapshot.put("email",email);
      jdbc.update("insert into payment_orders(user_id,plan_version_id,provider,payment_method,currency,amount_minor,granted_points,idempotency_key,gateway_snapshot,test_mode) values(?,?,?,?,'CNY',?,?,?,?::jsonb,?) on conflict(user_id,idempotency_key) do nothing",user,planVersionId,provider,text(method,"type"),plan.get("price_cents"),plan.get("grant_points"),key,PaymentGateways.write(snapshot),test(config));
      var saved=jdbc.queryForMap("select * from payment_orders where user_id=? and idempotency_key=?",user,key);checkRequest(saved,planVersionId,paymentMethod);return (UUID)saved.get("id");
    });
    if("paypal".equals(jdbc.queryForObject("select provider from payment_orders where id=?",String.class,id))){paypal.checkout(id);return order(user,id);}
    UUID lease=UUID.randomUUID();var row=tx.execute(status->{
      var order=jdbc.queryForMap("select * from payment_orders where id=? for update",id);
      if(!Set.of("pending","payment_processing").contains(text(order,"status"))||order.get("checkout_url")!=null||order.get("checkout_action")!=null)return null;
      if(Boolean.TRUE.equals(order.get("checkout_uncertain")))throw new ResponseStatusException(HttpStatus.CONFLICT,"渠道订单创建结果待确认，请在支付订单中查询或联系管理员，勿重复下单");
      if(order.get("checkout_started_at") instanceof Timestamp started&&started.toInstant().isAfter(Instant.now().minusSeconds(90))&&order.get("checkout_lease")!=null)return null;
      if(((Timestamp)order.get("created_at")).toInstant().isBefore(Instant.now().minus(Duration.ofHours(23))))throw new ResponseStatusException(HttpStatus.CONFLICT,"订单已超出安全重试时限，请到账单核对或联系管理员");
      jdbc.update("update payment_orders set checkout_lease=?,checkout_started_at=now(),checkout_attempts=checkout_attempts+1,checkout_uncertain=(provider='creem'),updated_at=now() where id=?",lease,id);return order;
    });
    if(row!=null){PaymentGateways.Checkout checkout=null;try {
      checkout=gateways.create(text(row,"provider"),gatewayOrder(row,payerIp));
      jdbc.update("update payment_orders set provider_order_id=coalesce(provider_order_id,?),checkout_url=?,checkout_action=?::jsonb,status=case when status='pending' then 'payment_processing' else status end,failure_reason=null,checkout_uncertain=false,checkout_lease=null,updated_at=now() where id=? and checkout_lease=?",checkout.reference(),checkout.url(),checkout.action()==null?null:PaymentGateways.write(checkout.action()),id,lease);
    }catch(Exception failure){
      if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
      boolean uncertain="creem".equals(text(row,"provider"))&&(failure instanceof PaymentGateways.UncertainCheckoutException||checkout!=null);
      String reason=uncertain?"渠道订单创建结果待确认，请在支付订单中查询或联系管理员，勿重复下单":"收银台暂不可用，订单已保留，请使用原订单重试或查询账单";
      jdbc.update("update payment_orders set checkout_uncertain=?,failure_reason=?,checkout_lease=null,updated_at=now() where id=? and checkout_lease=?",uncertain,reason,id,lease);
      throw unavailable(reason);
    }}
    return order(user,id);
  }
  private void checkRequest(Map<String,Object> row,UUID plan,String method){if(!plan.equals(row.get("plan_version_id"))||!(text(row,"payment_method").equals(method)||(text(row,"provider")+":"+text(row,"payment_method")).equals(method)))throw new ResponseStatusException(HttpStatus.CONFLICT,"同一请求标识不能用于不同套餐或支付方式");}
  public Map<String,Object> order(UUID user,UUID id){var rows=jdbc.queryForList("select "+PUBLIC_COLUMNS+" from payment_orders where id=? and user_id=?",id,user);if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"订单不存在");return localizedOrder(rows.getFirst());}
  private Map<String,Object> localizedOrder(Map<String,Object> row){
    Object action=row.get("checkout_action");if(action!=null&&!(action instanceof Map<?,?>))try{row.put("checkout_action",PaymentGateways.JSON.readValue(action.toString(),new TypeReference<Map<String,Object>>(){}));}catch(Exception e){row.put("checkout_action",null);}
    String reason=text(row,"failure_reason");if(!reason.isBlank())row.put("failure_key",com.dreamspace.user.localization.UserMessageKeys.key(reason,"payment.unconfirmed"));return row;
  }
  public Map<String,Object> orders(UUID user,UUID before,int limit){if(limit<1||limit>50)throw bad("分页大小无效");var rows=jdbc.queryForList("select "+PUBLIC_COLUMNS+" from payment_orders where user_id=? and (?::uuid is null or (created_at,id)<(select created_at,id from payment_orders where id=? and user_id=?)) order by created_at desc,id desc limit ?",user,before,before,user,limit+1);boolean more=rows.size()>limit;if(more)rows.removeLast();rows.forEach(this::localizedOrder);return Map.of("items",rows,"nextCursor",more?rows.getLast().get("id"):"");}
  public Map<String,Object> resume(UUID user,UUID id){var row=order(user,id);if(!Set.of("pending","payment_processing").contains(text(row,"status")))return row;if("paypal".equals(text(row,"provider"))){paypal.confirm(user,id,null);return order(user,id);}if(Set.of("wechat","alipay").contains(text(row,"provider"))){try{var notice=gateways.query(text(row,"provider"),gatewayOrder(jdbc.queryForMap("select * from payment_orders where id=?",id)));if(notice.paid()||notice.failed())applyNotice(text(row,"provider"),id,notice);return order(user,id);}catch(Exception e){throw unavailable("支付状态查询暂不可用，请稍后重试");}}String key=jdbc.queryForObject("select idempotency_key from payment_orders where id=? and user_id=?",String.class,id,user);return create(user,(UUID)row.get("plan_version_id"),text(row,"provider")+":"+text(row,"payment_method"),key);}
  public Map<String,Object> confirmPaypal(UUID user,UUID id,String token){order(user,id);paypal.confirm(user,id,token);return order(user,id);}
  public void paypalWebhook(Map<String,String> headers,String raw){paypal.webhook(headers,raw);}
  @org.springframework.scheduling.annotation.Scheduled(fixedDelay=15000,initialDelay=15000)
  public void recoverPaypal(){paypal.recover();}
  private PaymentGateways.Order gatewayOrder(Map<String,Object> row){return gatewayOrder(row,"");}
  private PaymentGateways.Order gatewayOrder(Map<String,Object> row,String payerIp){
    Map<String,Object> snapshot=read(row.get("gateway_snapshot"),new TypeReference<>(){});Map<String,Object> config;Map<String,Object> method;String name,code,email,success,cancel;
    if(snapshot.isEmpty()) { // Compatibility for orders created before V45; no data repair.
      Settings current=settings();config=current.configs.getOrDefault(text(row,"provider"),Map.of());
      if("stripe".equals(text(row,"provider"))){var legacy=jdbc.queryForMap("select test_mode,stripe_encrypted_secret,stripe_encrypted_webhook_secret from system_payment_settings where id=1");if(legacy.get("stripe_encrypted_secret")!=null){config=new LinkedHashMap<>();boolean oldTest=Boolean.TRUE.equals(legacy.get("test_mode"));config.put("testMode",oldTest);config.put(oldTest?"sandboxApiKey":"apiKey",legacy.get("stripe_encrypted_secret"));config.put(oldTest?"sandboxWebhookSecret":"webhookSecret",Objects.toString(legacy.get("stripe_encrypted_webhook_secret"),""));}}
      method=Map.of("type",text(row,"payment_method"));var plan=jdbc.queryForMap("select p.name,p.code from plan_versions pv join plans p on p.id=pv.plan_id where pv.id=?",row.get("plan_version_id"));name=text(plan,"name");code=text(plan,"code");email=jdbc.queryForObject("select email from users where id=?",String.class,row.get("user_id"));success=current.success;cancel=current.cancel;
    }else {config=object(snapshot.get("config"));method=object(snapshot.get("method"));name=text(snapshot,"planName");code=text(snapshot,"planCode");email=text(snapshot,"email");success=text(snapshot,"successUrl");cancel=text(snapshot,"cancelUrl");}
    Map<String,Object> plain=PaymentConfiguration.decrypted(config,cipher);
    if(!text(plain,"returnUrl").isBlank())plain.put("returnUrl",appendOrder(text(plain,"returnUrl"),(UUID)row.get("id")));
    if(!text(plain,"notifyUrl").isBlank())plain.put("notifyUrl",appendOrder(text(plain,"notifyUrl"),(UUID)row.get("id")));
    return new PaymentGateways.Order((UUID)row.get("id"),(UUID)row.get("user_id"),email,name,code,((Number)row.get("amount_minor")).longValue(),((Number)row.get("granted_points")).longValue(),((Timestamp)row.get("created_at")).toInstant(),(snapshot.isEmpty()?test(config):Boolean.TRUE.equals(row.get("test_mode"))),plain,method,appendOrder(success,(UUID)row.get("id")),appendOrder(cancel,(UUID)row.get("id")),payerIp);
  }
  static String appendOrder(String url,UUID id){String delimiter=url.contains("#")?(url.substring(url.indexOf('#')).contains("?")?"&":"?"):(url.contains("?")?"&":"?");return url+delimiter+"order_id="+id;}
  @SuppressWarnings("unchecked") private static Map<String,Object> object(Object value){if(!(value instanceof Map<?,?>))throw bad("支付订单快照无效");return (Map<String,Object>)value;}
  private <T>T read(Object value,TypeReference<T> type){try{return PaymentGateways.JSON.readValue(Objects.toString(value,"{}"),type);}catch(Exception e){throw unavailable("支付配置或订单快照无法读取");}}

  public PaymentGateways.Notice webhook(String provider,String signature,String raw){return webhook(provider,signature,raw,Map.of(),null);}
  public PaymentGateways.Notice webhook(String provider,String signature,String raw,Map<String,String> headers,UUID directId){
    if(!PROVIDERS.contains(provider))throw bad("支付回调渠道无效");if(raw==null||raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65536)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"支付回调过大");
    UUID id=directId==null?PaymentGateways.orderId(provider,raw):directId;var rows=jdbc.queryForList("select * from payment_orders where id=? and provider=?",id,provider);if(rows.isEmpty())throw bad("支付订单不存在或渠道不匹配");var row=rows.getFirst();
    PaymentGateways.Notice notice;
    try{notice=gateways.verify(provider,raw,signature,headers,gatewayOrder(row),text(row,"provider_order_id"));}catch(ResponseStatusException e){throw e;}catch(Exception e){throw PaymentGateways.unauthorized();}
    applyNotice(provider,id,notice);
    return notice;
  }
  private void applyNotice(String provider,UUID id,PaymentGateways.Notice notice){
    tx.executeWithoutResult(status->{
      var locked=jdbc.queryForMap("select * from payment_orders where id=? for update",id);
      var previous=jdbc.queryForList("select order_id,processed_at from payment_events where provider=? and event_id=?",provider,notice.eventId());
      if(!previous.isEmpty()){if(!id.equals(previous.getFirst().get("order_id")))throw bad("支付事件与订单不匹配");if(previous.getFirst().get("processed_at")!=null)return;}
      if(notice.paid()) {
        String reference=text(locked,"settled_reference");if(!reference.isBlank()&&!reference.equals(notice.reference()))throw bad("支付成交标识与订单不匹配");
        if(!Set.of("epay","waffo_pancake").contains(provider)&&!text(locked,"provider_order_id").isBlank()&&!text(locked,"provider_order_id").equals(notice.reference()))throw bad("支付会话与订单不匹配");
        jdbc.update("update payment_orders set settled_reference=coalesce(settled_reference,?) where id=?",notice.reference(),id);
      }
      // Store only audit fields, never customer details or full provider payloads.
      jdbc.update("insert into payment_events(provider,event_id,order_id,event_type,payload) values(?,?,?,?,?::jsonb) on conflict(provider,event_id) do nothing",provider,notice.eventId(),id,notice.eventType(),PaymentGateways.write(Map.of("reference",notice.reference(),"amountMinor",notice.amount(),"currency",notice.currency(),"paid",notice.paid())));
      var event=jdbc.queryForMap("select order_id from payment_events where provider=? and event_id=?",provider,notice.eventId());if(!id.equals(event.get("order_id")))throw bad("支付事件与订单不匹配");
      // A late success is authoritative. Failures never undo an already credited order.
      if(notice.paid())creditLocked(locked);
      else if(notice.failed())jdbc.update("update payment_orders set status='failed',failure_reason='支付未完成',updated_at=now() where id=? and status in ('pending','payment_processing')",id);
      jdbc.update("update payment_events set processed_at=now() where provider=? and event_id=?",provider,notice.eventId());
    });
  }
  private void creditLocked(Map<String,Object> order){
    UUID id=(UUID)order.get("id");if(Set.of("credited","refunded","refund_requested","refund_failed").contains(text(order,"status")))return;
    UUID user=(UUID)order.get("user_id");
    UUID subscription=jdbc.queryForObject("insert into subscriptions(user_id,plan_version_id,plan_code_snapshot,price_cents,granted_points) select ?,pv.id,p.code,?,? from plan_versions pv join plans p on p.id=pv.plan_id where pv.id=? returning id",UUID.class,user,order.get("amount_minor"),order.get("granted_points"),order.get("plan_version_id"));
    UUID transaction=jdbc.queryForObject("insert into credit_transactions(user_id,type,points,idempotency_key,note) values(?,'recharge',?,?,?) returning id",UUID.class,user,order.get("granted_points"),"payment:"+id,"在线充值 · "+text(order,"provider"));
    jdbc.update("insert into credit_grants(subscription_id,user_id,granted_points,source,source_transaction_id) values(?,?,?,'subscription',?)",subscription,user,order.get("granted_points"),transaction);
    if(jdbc.update("update credit_accounts set available_points=available_points+?,updated_at=now() where user_id=?",order.get("granted_points"),user)!=1)throw new IllegalStateException("额度账户不存在");
    jdbc.update("update payment_orders set status='credited',checkout_uncertain=false,paid_at=coalesce(paid_at,now()),credited_at=now(),credit_transaction_id=?,updated_at=now() where id=?",transaction,id);
  }
  @org.springframework.scheduling.annotation.Scheduled(fixedDelay=60000,initialDelay=30000)
  public void recoverDirectPayments(){
    var due=jdbc.queryForList("select id,provider from payment_orders where provider in ('wechat','alipay') and status in ('pending','payment_processing') and created_at>now()-interval '23 hours' and (next_query_at is null or next_query_at<=now()) and (query_lease_until is null or query_lease_until<now()) order by created_at limit 50");
    for(var candidate:due){UUID id=(UUID)candidate.get("id");String provider=text(candidate,"provider");try{
      int claimed=jdbc.update("update payment_orders set query_lease_until=now()+interval '45 seconds',next_query_at=now()+interval '2 minutes' where id=? and (query_lease_until is null or query_lease_until<now())",id);if(claimed!=1)continue;
      var row=jdbc.queryForMap("select * from payment_orders where id=?",id);var notice=gateways.query(provider,gatewayOrder(row));if(notice.paid()||notice.failed())applyNotice(provider,id,notice);
    }catch(Exception ignored){/* Retry through next_query_at. No order or credential data is logged. */}finally{jdbc.update("update payment_orders set query_lease_until=null where id=?",id);}}
  }
  @Transactional public Map<String,Object> requestRefund(UUID userId, UUID id, String reason) {
    return new com.dreamspace.shared.payment.PaymentRefundLedger(jdbc).request(userId,id,reason);
  }
  private static ResponseStatusException bad(String reason){return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);}
  private static ResponseStatusException unavailable(String reason){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,reason);}
}
