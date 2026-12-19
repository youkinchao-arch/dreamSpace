package com.dreamspace.admin.settings;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.payment.PaymentConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/system-settings/payment")
public class PaymentSettingsAdminController {
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  private final ObjectMapper json = new ObjectMapper();

  public PaymentSettingsAdminController(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String activeKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys) {
    this.jdbc = jdbc; this.cipher = new CredentialCipher(activeKey, previousKeys);
  }

  @GetMapping
  public Response get() {
    Map<String,Object> row = jdbc.queryForMap("select enabled,provider,test_mode,merchant_region,currency,wechat_enabled,alipay_enabled,unionpay_enabled,visa_enabled,mastercard_enabled,stripe_encrypted_secret,stripe_encrypted_webhook_secret,airwallex_encrypted_client_id,airwallex_encrypted_client_secret,airwallex_encrypted_webhook_secret,success_url,cancel_url,updated_by,updated_at,gateway_configs,payment_methods,version from system_payment_settings where id=1");
    return new Response(bool(row.get("enabled")), text(row.get("provider")), bool(row.get("test_mode")), text(row.get("merchant_region")), text(row.get("currency")),
        configured(row.get("stripe_encrypted_secret")), configured(row.get("stripe_encrypted_webhook_secret")), configured(row.get("airwallex_encrypted_client_id")),
        configured(row.get("airwallex_encrypted_client_secret")), configured(row.get("airwallex_encrypted_webhook_secret")), text(row.get("success_url")), text(row.get("cancel_url")), text(row.get("updated_by")), text(row.get("updated_at")), bool(row.get("wechat_enabled")), bool(row.get("alipay_enabled")), bool(row.get("unionpay_enabled")), bool(row.get("visa_enabled")), bool(row.get("mastercard_enabled")), PaymentConfiguration.exposed(persistedConfigs(row)), readMethods(row.get("payment_methods")), ((Number)row.get("version")).longValue());
  }

  @PutMapping @Transactional
  public Response save(@RequestBody Request request, HttpServletRequest http) {
    if (request == null || request.version()==null || !java.util.Set.of("epay","stripe","creem","waffo_pancake","waffo","airwallex","paypal","wechat","alipay").contains(request.provider()) || !"CNY".equals(request.currency())) throw bad("支付服务商或币种配置无效");
    if (request.merchantRegion() == null || request.merchantRegion().length() > 32) throw bad("商户地区无效");
    var current=jdbc.queryForMap("select * from system_payment_settings where id=1 for update");
    if(request.version()!=null&&request.version().longValue()!=((Number)current.get("version")).longValue())throw new ResponseStatusException(HttpStatus.CONFLICT,"支付配置已被其他管理员修改，请重新加载后再保存");
    Map<String,Map<String,Object>> configs;
    List<Map<String,Object>> methods;
    try { configs=PaymentConfiguration.merge(persistedConfigs(current),request.gatewayConfigs(),cipher);methods=PaymentConfiguration.methods(request.paymentMethods()); }
    catch(IllegalArgumentException e){throw bad(e.getMessage());}
    catch(IllegalStateException e){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"服务端凭据加密配置不可用");}
    jdbc.update("update system_payment_settings set enabled=?,provider=?,test_mode=?,merchant_region=?,currency=?,wechat_enabled=?,alipay_enabled=?,unionpay_enabled=?,visa_enabled=?,mastercard_enabled=?,stripe_encrypted_secret=coalesce(?,stripe_encrypted_secret),stripe_encrypted_webhook_secret=coalesce(?,stripe_encrypted_webhook_secret),airwallex_encrypted_client_id=coalesce(?,airwallex_encrypted_client_id),airwallex_encrypted_client_secret=coalesce(?,airwallex_encrypted_client_secret),airwallex_encrypted_webhook_secret=coalesce(?,airwallex_encrypted_webhook_secret),success_url=?,cancel_url=?,gateway_configs=?::jsonb,payment_methods=?::jsonb,updated_by=?,updated_at=now(),version=version+1 where id=1",
        request.enabled(), request.provider(), request.testMode(), safe(request.merchantRegion()), request.currency(), request.wechatEnabled(), request.alipayEnabled(), request.unionpayEnabled(), request.visaEnabled(), request.mastercardEnabled(), encrypt(request.stripeSecret()), encrypt(request.stripeWebhookSecret()), encrypt(request.airwallexClientId()), encrypt(request.airwallexClientSecret()), encrypt(request.airwallexWebhookSecret()), safeUrl(request.successUrl()), safeUrl(request.cancelUrl()), writeJson(configs), writeJson(methods), actor(http));
    return get();
  }

  private String encrypt(String value) { if (value == null || value.isBlank()) return null; try { return cipher.encrypt(value.trim()); } catch (RuntimeException e) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "服务端凭据加密未配置，无法保存支付密钥"); } }
  private Map<String,Map<String,Object>> persistedConfigs(Map<String,Object> row){
    var configs=readConfigs(row.get("gateway_configs"));
    if(!configs.containsKey("stripe")&&configured(row.get("stripe_encrypted_secret"))){var c=new LinkedHashMap<String,Object>();boolean test=bool(row.get("test_mode"));c.put("enabled",bool(row.get("enabled")));c.put("testMode",test);c.put(test?"sandboxApiKey":"apiKey",row.get("stripe_encrypted_secret"));if(configured(row.get("stripe_encrypted_webhook_secret")))c.put(test?"sandboxWebhookSecret":"webhookSecret",row.get("stripe_encrypted_webhook_secret"));configs.put("stripe",c);}
    return configs;
  }
  private Map<String,Map<String,Object>> readConfigs(Object value){if(value==null)return new LinkedHashMap<>();try{return json.readValue(String.valueOf(value),new TypeReference<>(){});}catch(Exception e){throw new IllegalStateException("支付配置无法读取");}}
  private List<Map<String,Object>> readMethods(Object value){if(value==null)return new ArrayList<>();try{return json.readValue(String.valueOf(value),new TypeReference<>(){});}catch(Exception e){throw new IllegalStateException("支付方式无法读取");}}
  private String writeJson(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw bad("支付配置格式无效");}}
  private String actor(HttpServletRequest request) { Object value=request.getAttribute("dreamspace.admin.employeeNo"); return value==null?"admin":value.toString(); }
  private static String safe(String value) { return value == null ? "" : value.trim(); }
  private static String safeUrl(String value) { try {return PaymentConfiguration.url(safe(value));}catch(IllegalArgumentException e){throw bad(e.getMessage());} }
  private static boolean configured(Object value) { return value != null && !String.valueOf(value).isBlank(); }
  private static boolean bool(Object value) { return Boolean.TRUE.equals(value); }
  private static String text(Object value) { return value == null ? "" : String.valueOf(value); }
  private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
  public record Request(boolean enabled,String provider,boolean testMode,String merchantRegion,String currency,String stripeSecret,String stripeWebhookSecret,String airwallexClientId,String airwallexClientSecret,String airwallexWebhookSecret,String successUrl,String cancelUrl,boolean wechatEnabled,boolean alipayEnabled,boolean unionpayEnabled,boolean visaEnabled,boolean mastercardEnabled,Map<String,Map<String,Object>> gatewayConfigs,List<Map<String,Object>> paymentMethods,Long version) {}
  public record Response(boolean enabled,String provider,boolean testMode,String merchantRegion,String currency,boolean stripeSecretConfigured,boolean stripeWebhookSecretConfigured,boolean airwallexClientIdConfigured,boolean airwallexClientSecretConfigured,boolean airwallexWebhookSecretConfigured,String successUrl,String cancelUrl,String updatedBy,String updatedAt,boolean wechatEnabled,boolean alipayEnabled,boolean unionpayEnabled,boolean visaEnabled,boolean mastercardEnabled,Map<String,Map<String,Object>> gatewayConfigs,List<Map<String,Object>> paymentMethods,long version) {}
}
