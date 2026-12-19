package com.dreamspace.user.payment;
import com.dreamspace.user.auth.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class PaymentHttpTest {
 PaymentService service;UserAuthService auth;MockMvc mvc;UUID user=UUID.randomUUID(),order=UUID.randomUUID();
 @BeforeEach void setup(){service=mock(PaymentService.class);auth=mock(UserAuthService.class);when(auth.require("token")).thenReturn(new UserAuthService.Session(user,"payer",Instant.now().plusSeconds(60),0,0));mvc=MockMvcBuilders.standaloneSetup(new PaymentController(auth,service)).setControllerAdvice(new PaymentErrorHandler(),new UserAuthErrorHandler()).build();}
 @Test void ordersRequireLoginAndUseAuthenticatedOwner()throws Exception{mvc.perform(get("/api/user/payments/orders/"+order)).andExpect(status().isUnauthorized());verifyNoInteractions(service);mvc.perform(get("/api/user/payments/orders/"+order).header("Authorization","Bearer token")).andExpect(status().isOk());verify(service).order(user,order);mvc.perform(post("/api/user/payments/orders/"+order+"/resume").header("Authorization","Bearer token")).andExpect(status().isOk());verify(service).resume(user,order);}
 @Test void createOrderUsesRealIpOnlyWhenRequestComesFromConfiguredProxy()throws Exception{
  UUID plan=UUID.randomUUID();String key="payment-request-1";when(service.create(any(),any(),any(),any(),any())).thenReturn(Map.of("id",order));
  mvc=MockMvcBuilders.standaloneSetup(new PaymentController(auth,service,"127.0.0.1/32")).setControllerAdvice(new PaymentErrorHandler(),new UserAuthErrorHandler()).build();
  mvc.perform(post("/api/user/payments/orders").header("Authorization","Bearer token").header("Idempotency-Key",key).header("X-Real-IP","1.2.3.4").contentType("application/json").content("{\"planVersionId\":\""+plan+"\",\"paymentMethod\":\"wechat:h5\",\"idempotencyKey\":\""+key+"\"}"))
    .andExpect(status().isOk());
  verify(service).create(user,plan,"wechat:h5",key,"1.2.3.4");
 }
 @Test void wechatH5RejectsMissingPublicClientIpBeforeCreatingAnOrder()throws Exception{
  String key="wechat-h5-request";
  mvc.perform(post("/api/user/payments/orders").header("Authorization","Bearer token").header("Idempotency-Key",key).contentType("application/json").content("{\"planVersionId\":\""+order+"\",\"paymentMethod\":\"wechat:h5\",\"idempotencyKey\":\""+key+"\"}"))
    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.message").value("微信 H5 支付需要可信代理提供公网客户端 IP，请检查可信代理配置后重试"));
  verifyNoInteractions(service);
 }
 @Test void callbacksRejectOversizeBeforeCallingBusinessLogicAndOnlyEpayAcceptsGet()throws Exception{mvc.perform(post("/api/user/payments/webhooks/stripe").content("x".repeat(65537))).andExpect(status().isPayloadTooLarge());mvc.perform(get("/api/user/payments/webhooks/stripe")).andExpect(status().isMethodNotAllowed());verifyNoInteractions(service);}
 @Test void callbackPassesRawBodyAndReturnsSignedWaffoAcknowledgement()throws Exception{String body="{\"signed\":true}";when(service.webhook("waffo","sig",body)).thenReturn(new PaymentGateways.Notice(order,"event","PAYMENT_NOTIFICATION","ref",1000,"CNY",true,false,"{\"message\":\"success\"}","response-signature"));mvc.perform(post("/api/user/payments/webhooks/waffo").header("X-SIGNATURE","sig").content(body)).andExpect(status().isOk()).andExpect(header().string("X-SIGNATURE","response-signature")).andExpect(content().json("{\"message\":\"success\"}"));verifyNoInteractions(auth);}
 @Test void paymentBusinessErrorsRetainTheirStatusAndMessage()throws Exception{when(service.order(user,order)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"订单不存在"));mvc.perform(get("/api/user/payments/orders/"+order).header("Authorization","Bearer token")).andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("订单不存在"));mvc.perform(get("/api/user/payments/orders/not-a-uuid").header("Authorization","Bearer token")).andExpect(status().isBadRequest());}

 @Test void paypalConfirmRequiresOwnerAndNeverUsesGetToCapture()throws Exception{
  mvc.perform(post("/api/user/payments/orders/"+order+"/confirm").contentType("application/json").content("{}" )).andExpect(status().isUnauthorized());
  mvc.perform(post("/api/user/payments/orders/"+order+"/confirm").header("Authorization","Bearer token").contentType("application/json").content("{\"token\":\"PPORDER\"}")).andExpect(status().isOk());verify(service).confirmPaypal(user,order,"PPORDER");
  mvc.perform(get("/api/user/payments/orders/"+order+"/confirm").header("Authorization","Bearer token")).andExpect(status().isMethodNotAllowed());
 }
 @Test void paypalWebhookCollectsAllTransmissionHeadersAndRejectsDuplicateOrMissingHeaders()throws Exception{
  mvc.perform(post("/api/user/payments/webhooks/paypal").content("{}")).andExpect(status().isUnauthorized());verifyNoInteractions(service);
  mvc.perform(post("/api/user/payments/webhooks/paypal").header("paypal-transmission-id","id").header("paypal-transmission-time","time").header("paypal-cert-url","cert").header("paypal-auth-algo","algo").header("paypal-transmission-sig","sig").content("{}")).andExpect(status().isOk()).andExpect(content().string("ok"));
  verify(service).paypalWebhook(Map.of("paypal-transmission-id","id","paypal-transmission-time","time","paypal-cert-url","cert","paypal-auth-algo","algo","paypal-transmission-sig","sig"),"{}");verifyNoInteractions(auth);
  clearInvocations(service);
  mvc.perform(post("/api/user/payments/webhooks/paypal").header("paypal-transmission-id","one","two").content("{}")).andExpect(status().isBadRequest());verifyNoInteractions(service);
 }
}
