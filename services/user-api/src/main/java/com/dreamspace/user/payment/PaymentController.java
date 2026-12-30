package com.dreamspace.user.payment;
import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/user/payments")
public class PaymentController {
  private final UserAuthService auth; private final PaymentService service; private final PaymentClientIpResolver clientIpResolver;
  public PaymentController(UserAuthService auth,PaymentService service){this(auth,service,"");}
  @Autowired public PaymentController(UserAuthService auth,PaymentService service,@Value("${dream-space.payment.trusted-proxy-cidrs:}") String trustedProxyCidrs){this.auth=auth;this.service=service;this.clientIpResolver=new PaymentClientIpResolver(trustedProxyCidrs);}
  @GetMapping("/plans") public List<Map<String,Object>> plans(HttpServletRequest request){auth.require(token(request));return service.plans();}
  @GetMapping("/methods") public List<Map<String,Object>> methods(HttpServletRequest request){return service.methods(auth.require(token(request)).userId());}
  @PostMapping("/orders") public Map<String,Object> create(HttpServletRequest request,@RequestBody Request body){String key=request.getHeader("Idempotency-Key");if(key!=null&&(body==null||!key.equals(body.idempotencyKey())))throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"请求标识不一致");UUID userId=auth.require(token(request)).userId();String method=body==null?null:body.paymentMethod();String payerIp=clientIpResolver.resolve(request);if(("wechat:h5".equals(method)||"h5".equals(method))&&!WechatPayments.publicClientIp(payerIp))throw new org.springframework.web.server.ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"微信 H5 支付需要可信代理提供公网客户端 IP，请检查可信代理配置后重试");return service.create(userId,body==null?null:body.planVersionId(),method,body==null?null:body.idempotencyKey(),payerIp);}
  @GetMapping("/orders/{id}") public Map<String,Object> get(HttpServletRequest request,@PathVariable UUID id){return service.order(auth.require(token(request)).userId(),id);}
  @PostMapping("/orders/{id}/refund") public Map<String,Object> refund(HttpServletRequest request,@PathVariable UUID id,@RequestBody RefundRequest body){return service.requestRefund(auth.require(token(request)).userId(),id,body==null?null:body.reason());}
  @GetMapping("/orders") public Map<String,Object> list(HttpServletRequest request,@RequestParam(required=false) UUID before,@RequestParam(defaultValue="20") int limit){return service.orders(auth.require(token(request)).userId(),before,limit);}
  @PostMapping("/orders/{id}/resume") public Map<String,Object> resume(HttpServletRequest request,@PathVariable UUID id){return service.resume(auth.require(token(request)).userId(),id);}
  @GetMapping("/orders/{id}/confirm") public ResponseEntity<Void> confirmRequiresPost(){return ResponseEntity.status(405).allow(HttpMethod.POST).build();}
  @PostMapping("/orders/{id}/confirm") public Map<String,Object> confirm(HttpServletRequest request,@PathVariable UUID id,@RequestBody(required=false) ConfirmRequest body){return service.confirmPaypal(auth.require(token(request)).userId(),id,body==null?null:body.token());}
  @RequestMapping(value="/webhooks/{provider}",method={RequestMethod.GET,RequestMethod.POST})
  public ResponseEntity<String> webhook(@PathVariable String provider,HttpServletRequest request) throws java.io.IOException {
    String raw;
    if("GET".equals(request.getMethod())) {if(!"epay".equals(provider))return ResponseEntity.status(405).build();raw=request.getQueryString();}
    else {if(request.getContentLengthLong()>65536)return ResponseEntity.status(413).build();byte[] bytes=request.getInputStream().readNBytes(65537);if(bytes.length>65536)return ResponseEntity.status(413).build();raw=new String(bytes,java.nio.charset.StandardCharsets.UTF_8);}
    if("paypal".equals(provider)) {
      var headers=new LinkedHashMap<String,String>();
      for(String name:List.of("paypal-transmission-id","paypal-transmission-time","paypal-cert-url","paypal-auth-algo","paypal-transmission-sig")) {
        var values=request.getHeaders(name);if(values==null||!values.hasMoreElements())return ResponseEntity.status(401).build();String value=values.nextElement();
        if(values.hasMoreElements()||value.length()>4096)return ResponseEntity.badRequest().build();headers.put(name,value);
      }
      service.paypalWebhook(headers,raw);return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body("ok");
    }
    if("wechat".equals(provider)||"alipay".equals(provider)){
      UUID directId=null;String query="wechat".equals(provider)?request.getQueryString():null;if(query!=null)for(String part:query.split("&")){String[] pair=part.split("=",2);if(java.net.URLDecoder.decode(pair[0],java.nio.charset.StandardCharsets.UTF_8).equals("order_id")&&pair.length==2)try{directId=UUID.fromString(java.net.URLDecoder.decode(pair[1],java.nio.charset.StandardCharsets.UTF_8));}catch(Exception ignored){}}
      var headers=new LinkedHashMap<String,String>();for(String key:List.of("Wechatpay-Timestamp","Wechatpay-Nonce","Wechatpay-Signature","Wechatpay-Serial")){String value=request.getHeader(key);if(value!=null)headers.put(key,value);}
      var result=service.webhook(provider,null,raw,headers,directId);return ResponseEntity.ok().contentType("wechat".equals(provider)?MediaType.APPLICATION_JSON:MediaType.TEXT_PLAIN).body(result.acknowledgment());
    }
    String header=switch(provider){case "stripe"->"Stripe-Signature";case "creem"->"creem-signature";case "waffo_pancake"->"X-Waffo-Signature";default->"X-SIGNATURE";};
    var result=service.webhook(provider,request.getHeader(header),raw);
    var response=ResponseEntity.ok().contentType("waffo".equals(provider)?MediaType.APPLICATION_JSON:MediaType.TEXT_PLAIN);
    if(!result.responseSignature().isBlank())response.header("X-SIGNATURE",result.responseSignature());return response.body(result.acknowledgment());
  }
  private String token(HttpServletRequest request){String h=request.getHeader("Authorization");if(h==null||!h.startsWith("Bearer "))throw new UserAuthService.UnauthorizedException();return h.substring(7);}
  public record Request(UUID planVersionId,String paymentMethod,String idempotencyKey){}
  public record ConfirmRequest(String token){}
  public record RefundRequest(String reason){}
}
