package com.dreamspace.shared.payment;

import com.dreamspace.shared.security.CredentialCipher;
import java.net.URI;
import java.util.*;

/** Allowlisted, flat gateway configuration. Credentials never leave the server. */
public final class PaymentConfiguration {
  private PaymentConfiguration() {}
  public static final Set<String> PROVIDERS = Set.of("epay", "stripe", "creem", "waffo_pancake", "waffo", "paypal", "wechat", "alipay");
  public static final Set<String> SECRETS = Set.of("md5Key", "apiKey", "webhookSecret", "privateKey", "sandboxApiKey", "sandboxWebhookSecret", "sandboxPrivateKey", "clientSecret", "sandboxClientSecret", "apiV3Key");
  private static final Set<String> COMMON = Set.of("enabled", "testMode", "notifyUrl", "returnUrl");
  private static final Map<String, Set<String>> FIELDS = Map.of(
      "wechat", Set.of("appId","merchantId","serialNumber","privateKey","apiV3Key","publicKey","publicKeyId","h5Domain","h5Name"),
      "alipay", Set.of("appId","privateKey","publicKey","sellerId","sandboxAppId","sandboxPrivateKey","sandboxPublicKey","sandboxSellerId","gatewayUrl"),
      "paypal", Set.of("clientId","clientSecret","webhookId","merchantId","sandboxClientId","sandboxClientSecret","sandboxWebhookId","sandboxMerchantId"),
      "epay", Set.of("endpoint","merchantId","signType","md5Key","privateKey","publicKey"),
      "stripe", Set.of("apiKey","webhookSecret","sandboxApiKey","sandboxWebhookSecret","products"),
      "creem", Set.of("apiKey","webhookSecret","sandboxApiKey","sandboxWebhookSecret","products"),
      "waffo_pancake", Set.of("merchantId","privateKey","publicKey","sandboxPublicKey","storeId","sandboxStoreId","products"),
      "waffo", Set.of("merchantId","apiKey","privateKey","publicKey","sandboxApiKey","sandboxPrivateKey","sandboxPublicKey"));
  public static String text(Map<String,?> fields,String key) { Object value=fields.get(key); return value instanceof String s?s:""; }
  public static boolean test(Map<String,?> fields) { return !Boolean.FALSE.equals(fields.get("testMode")); }
  public static String environmentKey(Map<String,?> config,String key) { return test(config)?"sandbox"+Character.toUpperCase(key.charAt(0))+key.substring(1):key; }
  public static String selected(Map<String,?> config,String key) { return text(config,environmentKey(config,key)); }

  public static Map<String,Map<String,Object>> merge(Map<String,Map<String,Object>> current,Map<String,Map<String,Object>> incoming,CredentialCipher cipher) {
    if(incoming==null) return current;
    if(incoming.size()>PROVIDERS.size()) throw invalid("支付网关数量无效");
    for(var gateway:incoming.entrySet()) {
      String provider=gateway.getKey(); if(!PROVIDERS.contains(provider)||gateway.getValue()==null)throw invalid("支付网关配置无效");
      Map<String,Object> target=current.computeIfAbsent(provider,k->new LinkedHashMap<>());
      for(var field:gateway.getValue().entrySet()) {
        String key=field.getKey(); Object value=field.getValue();
        if(!COMMON.contains(key)&&!FIELDS.get(provider).contains(key))throw invalid("不支持的支付配置字段："+key);
        if(key.equals("enabled")||key.equals("testMode")) { if(!(value instanceof Boolean))throw invalid("网关开关格式无效"); target.put(key,value);continue; }
        if(key.equals("products")) {target.put(key,products(value));continue;}
        if(SECRETS.contains(key)) {
          if(value==null||"".equals(value))continue;
          if(value instanceof Map<?,?> marker && marker.size()==1 && marker.get("configured") instanceof Boolean)continue;
          if(!(value instanceof String s)||s.length()>16384)throw invalid("密钥格式无效");
          if(s.isBlank())continue;
          target.put(key,cipher.encrypt(s.trim()));continue;
        }
        if(!(value instanceof String s)||s.length()>(key.toLowerCase(Locale.ROOT).contains("publickey")?16384:1000))throw invalid("支付配置字段格式无效："+key);
        s=s.trim(); if(key.endsWith("Url")||key.equals("endpoint")||key.equals("gatewayUrl"))s=url(s);
        if(key.equals("signType")&&!s.isEmpty()&&!Set.of("MD5","RSA").contains(s))throw invalid("易支付签名类型无效");
        target.put(key,s);
      }
    }
    return current;
  }
  private static List<Map<String,Object>> products(Object value) {
    if(!(value instanceof List<?> list)||list.size()>100)throw invalid("商品映射格式无效");
    var result=new ArrayList<Map<String,Object>>();var codes=new HashSet<String>();
    for(Object item:list) {
      if(!(item instanceof Map<?,?> row)||!Set.of("planCode","productId","sandboxProductId").containsAll(row.keySet()))throw invalid("商品映射字段无效");
      var target=new LinkedHashMap<String,Object>();
      for(String key:List.of("planCode","productId","sandboxProductId")) {
        Object field=row.getOrDefault(key,null);if(field!=null&&!(field instanceof String))throw invalid("商品映射字段无效");String s=field==null?"":field.toString().trim();
        if(s.length()>255)throw invalid("商品标识过长");target.put(key,s);
      }
      String code=text(target,"planCode");if(code.isBlank()||!codes.add(code))throw invalid("商品映射套餐编码为空或重复");result.add(target);
    }
    return result;
  }
  public static List<Map<String,Object>> methods(List<Map<String,Object>> incoming) {
    if(incoming==null)return List.of();if(incoming.size()>40)throw invalid("支付方式最多 40 项");
    var result=new ArrayList<Map<String,Object>>();var ids=new HashSet<String>();
    for(var row:incoming) {
      if(row==null||!Set.of("name","type","icon","provider","minAmountMinor","payMethodName").containsAll(row.keySet()))throw invalid("支付方式字段无效");
      String provider=text(row,"provider"),type=text(row,"type"),name=text(row,"name");
      if(!PROVIDERS.contains(provider)||!type.matches("[a-zA-Z0-9_-]{1,64}")||name.isBlank()||name.length()>60||!ids.add(provider+":"+type))throw invalid("支付方式名称、标识或网关无效或重复");
      String icon=text(row,"icon"),methodName=text(row,"payMethodName");if(icon.length()>100||methodName.length()>100)throw invalid("支付方式字段过长");
      if(provider.equals("wechat")&&!Set.of("native","h5").contains(type))throw invalid("微信支付方式须为 native 或 h5");
      if(provider.equals("alipay")&&!Set.of("page","wap").contains(type))throw invalid("支付宝支付方式须为 page 或 wap");
      if(provider.equals("paypal")&&!type.equals("paypal"))throw invalid("PayPal 支付方式须为 paypal");
      if(provider.equals("stripe")&&!Set.of("wechat","wechat_pay","alipay","unionpay","card","visa","mastercard").contains(type))throw invalid("Stripe 支付方式无效");
      if(provider.equals("epay")&&!Set.of("alipay","wxpay","wechat","qqpay","bank","unionpay").contains(type))throw invalid("易支付方式无效");
      Object min=row.getOrDefault("minAmountMinor",0);if(!(min instanceof Number n)||n.longValue()<0||n.longValue()>100000000||n.doubleValue()!=n.longValue())throw invalid("最低充值金额无效");
      result.add(new LinkedHashMap<>(Map.of("provider",provider,"type",type,"name",name.trim(),"icon",icon,"payMethodName",methodName,"minAmountMinor",n.longValue())));
    }
    return result;
  }
  public static Map<String,Map<String,Object>> exposed(Map<String,Map<String,Object>> configs) {
    var result=new LinkedHashMap<String,Map<String,Object>>();configs.forEach((provider,fields)->{var copy=new LinkedHashMap<>(fields);copy.replaceAll((key,value)->SECRETS.contains(key)?Map.of("configured",value instanceof String s&&!s.isBlank()):value);result.put(provider,copy);});return result;
  }
  public static Map<String,Object> decrypted(Map<String,Object> config,CredentialCipher cipher) {
    var result=new LinkedHashMap<>(config);result.replaceAll((k,v)->SECRETS.contains(k)&&v instanceof String s&&!s.isBlank()?cipher.decrypt(s):v);return result;
  }
  public static String product(Map<String,Object> config,String planCode) {
    Object products=config.get("products");if(!(products instanceof List<?> list))return "";
    for(Object item:list)if(item instanceof Map<?,?> row&&planCode.equals(row.get("planCode")))return Objects.toString(row.get(test(config)?"sandboxProductId":"productId"),"");return "";
  }
  public static boolean ready(String provider,Map<String,Object> c) {
    if(!Boolean.TRUE.equals(c.get("enabled")))return false;
    return switch(provider) {
      case "wechat" -> !test(c) && present(c,"appId","merchantId","serialNumber","privateKey","apiV3Key","publicKey","publicKeyId","notifyUrl") && text(c,"apiV3Key").length()>0;
      case "alipay" -> present(c,"notifyUrl") && Arrays.stream(new String[]{"appId","privateKey","publicKey","sellerId"}).allMatch(k->!selected(c,k).isBlank());
      case "epay" -> present(c,"endpoint","merchantId","notifyUrl") && ("RSA".equals(text(c,"signType"))?present(c,"privateKey","publicKey"):present(c,"md5Key"));
      case "paypal" -> Arrays.stream(new String[]{"clientId","clientSecret","webhookId","merchantId"}).allMatch(k->!selected(c,k).isBlank());
      case "stripe","creem" -> !selected(c,"apiKey").isBlank()&&!selected(c,"webhookSecret").isBlank();
      case "waffo_pancake" -> present(c,"merchantId","privateKey")&&!selected(c,"publicKey").isBlank()&&!selected(c,"storeId").isBlank();
      case "waffo" -> present(c,"merchantId","notifyUrl")&&!selected(c,"apiKey").isBlank()&&!selected(c,"privateKey").isBlank()&&!selected(c,"publicKey").isBlank();
      default -> false;
    };
  }
  private static boolean present(Map<String,Object> c,String...keys){return Arrays.stream(keys).allMatch(k->!text(c,k).isBlank());}
  public static String url(String value) {
    if(value==null||value.isBlank())return "";
    try {URI u=URI.create(value);if(u.getUserInfo()!=null||u.getHost()==null||(!"https".equals(u.getScheme())&&!("http".equals(u.getScheme())&&Set.of("127.0.0.1","localhost","[::1]").contains(u.getHost()))))throw invalid("支付地址须为 HTTPS（本机开发地址除外）");return value;}catch(IllegalArgumentException e){throw invalid("支付地址格式无效");}
  }
  private static IllegalArgumentException invalid(String message){return new IllegalArgumentException(message);}
}
