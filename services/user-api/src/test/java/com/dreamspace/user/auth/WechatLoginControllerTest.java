package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class WechatLoginControllerTest {
  private static final String PATH = "/api/user/auth/wechat";
  private static final String SITE = "https://example.test";
  private static final String ATTEMPT = "a".repeat(32);
  private static final String BROWSER = "b".repeat(32);
  private final WechatFlows flows = mock(WechatFlows.class);
  private final WechatAccounts accounts = mock(WechatAccounts.class);
  private final SliderChallengeService slider = mock(SliderChallengeService.class);
  private final WechatLoginConfig config = spy(new WechatLoginConfig(null,"","",SITE));
  private final Cookie cookie = new Cookie(WechatLoginController.COOKIE,BROWSER);
  private MockMvc http;

  @BeforeEach void setup() {
    http = MockMvcBuilders.standaloneSetup(new WechatLoginController(config,flows,accounts,slider))
        .setControllerAdvice(new UserAuthErrorHandler()).build();
  }

  @Test void optionsHaveOnlyChannelAvailabilityAndSetNoCookies() throws Exception {
    doReturn(new WechatLoginConfig.Options(false,true)).when(config).options();
    var result=http.perform(get(PATH+"/options")).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control","no-store")).andExpect(header().doesNotExist("Set-Cookie"))
        .andReturn().getResponse();
    var json = new ObjectMapper().readTree(result.getContentAsByteArray());
    assertEquals(2,json.size());
    assertTrue(json.get("service").asBoolean());
    assertFalse(json.get("website").asBoolean());
    verifyNoInteractions(flows,accounts);
  }

  @Test void startAcceptsOnlyTheConfiguredSiteAndKeepsBrowserProofHttpOnly() throws Exception {
    String request = "{\"channel\":\"website\",\"language\":\"en\"}";
    for (String origin : List.of("", "https://other.example.test", "null", "https://example.test:444")) {
      var action = post(PATH+"/start").contentType("application/json").content(request);
      if (!origin.isEmpty()) action.header("Origin",origin);
      http.perform(action.header("X-Forwarded-Host","example.test")).andExpect(status().isServiceUnavailable())
          .andExpect(header().doesNotExist("Set-Cookie"));
    }
    verifyNoInteractions(flows);
    when(flows.start(eq("website"),eq(true),anyString(),isNull())).thenReturn(new WechatFlows.Start(ATTEMPT,BROWSER,"https://open.weixin.qq.com/"));
    var response=http.perform(post(PATH+"/start").header("Origin",SITE).contentType("application/json").content(request))
        .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
        .andExpect(jsonPath("$.attempt").value(ATTEMPT)).andReturn().getResponse();
    String value = response.getHeader("Set-Cookie");
    for (String part : List.of("__Host-ds-wechat="+BROWSER,"Secure","HttpOnly","SameSite=Lax","Path=/","Max-Age=900"))
      assertTrue(value.contains(part));
    assertFalse(value.contains("Domain="));
    assertFalse(response.getContentAsString().contains(BROWSER));
  }

  @Test void existingBrowserProofIsRenewedAndMalformedJsonIsRejectedBeforeStarting() throws Exception {
    when(flows.start(eq("website"),eq(false),anyString(),eq(BROWSER)))
        .thenReturn(new WechatFlows.Start(ATTEMPT,BROWSER,"https://open.weixin.qq.com/"));
    http.perform(post(PATH+"/start").header("Origin",SITE).contentType("application/json")
        .content("{\"channel\":\"website\"}").cookie(cookie))
        .andExpect(status().isOk()).andExpect(cookie().value(WechatLoginController.COOKIE,BROWSER));
    verify(flows).start(eq("website"),eq(false),anyString(),eq(BROWSER));
    for (String path : List.of("/start","/complete","/register","/binding-codes","/bind","/cancel")) {
      http.perform(post(PATH+path).header("Origin",SITE).contentType("application/json")
          .content("{\"invalid\":").cookie(cookie))
          .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messageKey").value("errors.invalidRequest"))
          .andExpect(header().doesNotExist("Set-Cookie"));
    }
    verifyNoMoreInteractions(flows,accounts);
  }

  @Test void callbackHasOnlyFixedFirstPartyOutcomesWithoutQueryOrToken() throws Exception {
    for (String outcome : List.of("complete","cancelled","expired","failed")) {
      reset(flows);
      if (!outcome.equals("complete")) {
        RuntimeException error = switch(outcome) {
          case "cancelled" -> new WechatFlows.Declined();
          case "expired" -> WechatLoginConfig.expired();
          default -> new WechatOAuthClient.Unavailable();
        };
        doThrow(error).when(flows).callback(ATTEMPT,BROWSER,"abc");
      }
      http.perform(get(PATH+"/callback").param("state",ATTEMPT).param("code","abc")
          .param("next","https://other.example.test").cookie(cookie))
          .andExpect(status().isSeeOther()).andExpect(redirectedUrl("/#wechat/"+outcome))
          .andExpect(header().string("Cache-Control","no-store"))
          .andExpect(header().string("Referrer-Policy","no-referrer")).andExpect(content().string(""));
      verify(flows).callback(ATTEMPT,BROWSER,"abc");
    }
    reset(flows);
    http.perform(get(PATH+"/callback").param("state",ATTEMPT,ATTEMPT).param("code","abc").cookie(cookie))
        .andExpect(redirectedUrl("/#wechat/expired"));
    verifyNoInteractions(flows);
    doThrow(new WechatFlows.Declined()).when(flows).callback(ATTEMPT,BROWSER,null);
    http.perform(get(PATH+"/callback").param("state",ATTEMPT).param("code","one","two").cookie(cookie))
        .andExpect(redirectedUrl("/#wechat/cancelled"));
  }

  @Test void registrationRequiresTheInitiatingBrowserAndDoesNotEchoTheSubmittedProof() throws Exception {
    var input = new WechatAccounts.Registration(ATTEMPT,true,"ABCDEFGH2345");
    var session = new UserAuthService.RegistrationResult(UUID.randomUUID(),null,"session",Instant.now(),0,0);
    when(accounts.register(input,BROWSER)).thenReturn(session);
    var json=new ObjectMapper();
    com.fasterxml.jackson.databind.node.ObjectNode form=json.valueToTree(input);
    form.set("agreementVersions",json.valueToTree(RegistrationConsent.DOCUMENTS));
    var response = http.perform(post(PATH+"/register").header("Origin",SITE).cookie(cookie).contentType("application/json")
        .content(json.writeValueAsBytes(form))).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.token").value("session"))
        .andExpect(jsonPath("$.email").isEmpty()).andReturn().getResponse().getContentAsString();
    for (String value : List.of(input.invitationCode(),ATTEMPT,BROWSER)) {
      assertFalse(response.contains(value));
      assertFalse(input.toString().contains(value));
    }
    verify(accounts).register(input,BROWSER);
  }

  @Test void invitationIsOptionalButCannotBeCoercedFromOtherJsonTypes() throws Exception {
    var json=new ObjectMapper();
    var input=json.createObjectNode().put("attempt",ATTEMPT).put("agreementAccepted",true);
    input.set("agreementVersions",json.valueToTree(RegistrationConsent.DOCUMENTS));
    for (var bad : List.of("123456789012","true","[\"ABCDEFGH2345\"]","{}")) {
      var body=input.deepCopy().set("invitationCode",json.readTree(bad));
      http.perform(post(PATH+"/register").cookie(cookie).header("Origin",SITE).contentType("application/json")
          .content(json.writeValueAsBytes(body))).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.messageKey").value("errors.invalidInvitation"));
    }
    verifyNoInteractions(accounts);
    for (var body : List.of(input,input.deepCopy().putNull("invitationCode"),input.deepCopy().put("invitationCode",""))) {
      http.perform(post(PATH+"/register").cookie(cookie).header("Origin",SITE).contentType("application/json")
          .content(json.writeValueAsBytes(body))).andExpect(status().isOk());
    }
    verify(accounts,times(3)).register(argThat(r->r.invitationCode()==null || r.invitationCode().isBlank()),eq(BROWSER));
  }

  @Test void registrationRequiresExplicitBooleanConsentAndNeverCoercesNumericCodesOrPasswords() throws Exception {
    var json = new ObjectMapper();
    var input = json.createObjectNode().put("attempt",ATTEMPT).put("agreementAccepted",true);
    input.set("agreementVersions",json.valueToTree(RegistrationConsent.DOCUMENTS));
    for (var invalid : List.of(input.deepCopy().put("agreementAccepted","true"),
        input.deepCopy().put("agreementAccepted",1),input.deepCopy().put("agreementAccepted",false),
        input.deepCopy().putNull("agreementAccepted"),input.deepCopy().without("agreementAccepted"))) {
      http.perform(post(PATH+"/register").header("Origin",SITE).cookie(cookie).contentType("application/json")
          .content(json.writeValueAsBytes(invalid))).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.messageKey").value("errors.agreementRequired"))
          .andExpect(header().doesNotExist("Set-Cookie")).andExpect(jsonPath("$.token").doesNotExist());
    }
    for (var versions : List.of(List.of(), List.of("V1"),
        List.of("terms:2027-01-01","privacy:2027-01-01","ai:2027-01-01"),
        List.of("terms:2027-01-02","privacy:2027-01-02","privacy:2027-01-02"),
        List.of("terms:2027-01-02","privacy:2027-01-02","ai:2026-08-01"))) {
      var body=input.deepCopy().set("agreementVersions",json.valueToTree(versions));
      http.perform(post(PATH+"/register").header("Origin",SITE).cookie(cookie).contentType("application/json")
          .content(json.writeValueAsBytes(body))).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.messageKey").value("errors.agreementChanged"));
    }
    for (var invalid : List.of(input.deepCopy().put("verificationCode",123456),input.deepCopy().put("password",12345678),
        input.deepCopy().put("email",123),input.deepCopy().put("attempt",123),input.deepCopy().putNull("verificationCode"),
        input.deepCopy().put("email","old@example.test").put("password","old-password").put("verificationCode","123456"),
        input.deepCopy().put("confirmed",true))) {
      http.perform(post(PATH+"/register").header("Origin",SITE).cookie(cookie).contentType("application/json")
          .content(json.writeValueAsBytes(invalid))).andExpect(status().isBadRequest())
          .andExpect(header().doesNotExist("Set-Cookie")).andExpect(jsonPath("$.token").doesNotExist());
    }
    verifyNoInteractions(accounts,flows);
  }

  @Test void onlySameOriginCompletionReturnsASessionAndFirstTimeRequiresExplicitAction() throws Exception {
    String request = "{\"attempt\":\""+ATTEMPT+"\"}";
    for (String action : List.of("complete","register","binding-codes","bind","cancel")) {
      http.perform(post(PATH+"/"+action).contentType("application/json").content(request)
          .header("Origin","https://other.example.test").cookie(cookie)).andExpect(status().isServiceUnavailable());
    }
    verifyNoInteractions(accounts,flows);
    var session=new UserAuthService.RegistrationResult(UUID.randomUUID(),"test@example.test","test-session",Instant.now(),0,0);
    when(accounts.complete(ATTEMPT,BROWSER)).thenReturn(new WechatAccounts.Completion(true,null,572345),
        new WechatAccounts.Completion(false,session,0)).thenThrow(WechatLoginConfig.expired());
    http.perform(post(PATH+"/complete").contentType("application/json").content(request).header("Origin",SITE).cookie(cookie))
        .andExpect(status().isOk()).andExpect(jsonPath("$.bindingRequired").value(true))
        .andExpect(jsonPath("$.bindingExpiresInMs").value(572345))
        .andExpect(jsonPath("$.session").isEmpty());
    http.perform(post(PATH+"/complete").contentType("application/json").content(request).header("Origin",SITE).cookie(cookie))
        .andExpect(status().isOk()).andExpect(jsonPath("$.bindingRequired").value(false))
        .andExpect(jsonPath("$.bindingExpiresInMs").value(0))
        .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.session.token").value("test-session"));
    http.perform(post(PATH+"/complete").contentType("application/json").content(request).header("Origin",SITE).cookie(cookie))
        .andExpect(status().isGone()).andExpect(jsonPath("$.messageKey").value("errors.wechatExpired"));
    http.perform(post(PATH+"/cancel").contentType("application/json").content(request).header("Origin",SITE).cookie(cookie))
        .andExpect(status().isNoContent());
    verify(flows).cancel(ATTEMPT,BROWSER);
  }

  @Test void retiredMailNeverSendsAndBindingRequiresItsOwnPuzzle() throws Exception {
    var json = new ObjectMapper();
    String email = "existing@example.test";
    var input = json.createObjectNode().put("attempt",ATTEMPT).put("email",email).put("password","test-pw");
    http.perform(post(PATH+"/binding-codes").cookie(cookie).header("Origin",SITE).contentType("application/json")
        .content(json.writeValueAsBytes(input))).andExpect(status().isGone());
    input.put("confirmed",true);
    for (var invalid : List.of(input,input.deepCopy().put("sliderChallengeId","challenge").put("sliderX","33"),
        input.deepCopy().put("sliderChallengeId","challenge").put("sliderX",33.1))) {
      http.perform(post(PATH+"/bind").cookie(cookie).header("Origin",SITE).contentType("application/json")
          .content(json.writeValueAsBytes(invalid))).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.messageKey").value("errors.sliderInvalid"));
    }
    verifyNoInteractions(accounts,slider);
    input.put("sliderChallengeId","challenge").put("sliderX",33);
    doThrow(new UserAuthService.SliderInvalidException()).doNothing().when(slider)
        .verify("wechat_binding",email,"challenge",33);
    var post = post(PATH+"/bind").cookie(cookie).header("Origin",SITE).contentType("application/json")
        .content(json.writeValueAsBytes(input));
    http.perform(post).andExpect(status().isBadRequest()).andExpect(jsonPath("$.messageKey").value("errors.sliderInvalid"));
    verifyNoInteractions(accounts);
    http.perform(post).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
        .andExpect(header().doesNotExist("Set-Cookie")).andExpect(content().string(""));
    verify(accounts).bind(ATTEMPT,BROWSER,email,"test-pw");
    verifyNoMoreInteractions(accounts);
  }

  @Test void onlyExplicitBindingReceivesTheExistingSessionWithoutRegistering() throws Exception {
    var json = new ObjectMapper();
    var input = json.createObjectNode().put("attempt",ATTEMPT).put("email","user@example.test")
        .put("password","test-password").put("sliderChallengeId","slider").put("sliderX",33);
    for (var invalid : List.of(input,input.deepCopy().put("confirmed","true"),input.deepCopy().put("confirmed",false),
        input.deepCopy().put("confirmed",true).put("password",12345678),
        input.deepCopy().put("confirmed",true).put("verificationCode","123456"),
        input.deepCopy().put("confirmed",true).put("invitationCode","ABCDABCDABCD"))) {
      var rejected = http.perform(post(PATH+"/bind").cookie(cookie).header("Origin",SITE).contentType("application/json")
          .content(json.writeValueAsBytes(invalid))).andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.token").doesNotExist());
      if (!invalid.path("confirmed").isBoolean() || !invalid.path("confirmed").booleanValue())
        rejected.andExpect(jsonPath("$.messageKey").value("errors.invalidRequest"));
    }
    verifyNoInteractions(accounts,slider);
    var session = new UserAuthService.RegistrationResult(UUID.randomUUID(),"user@example.test","session",Instant.now(),70,90);
    when(accounts.bind(ATTEMPT,BROWSER,session.email(),"test-password")).thenReturn(session);
    input.put("confirmed",true);
    var result = http.perform(post(PATH+"/bind").cookie(cookie).header("Origin",SITE).contentType("application/json")
        .content(json.writeValueAsBytes(input))).andExpect(status().isOk())
        .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.token").value("session"))
        .andExpect(jsonPath("$.creditsRemaining").value(70)).andReturn().getResponse().getContentAsString();
    for (String secret : List.of(ATTEMPT,BROWSER,"test-password","123456","ABCDABCDABCD")) assertFalse(result.contains(secret));
    verify(slider).verify("wechat_binding",session.email(),"slider",33);
    verify(accounts).bind(ATTEMPT,BROWSER,session.email(),"test-password");
    verifyNoMoreInteractions(accounts);
  }
}
