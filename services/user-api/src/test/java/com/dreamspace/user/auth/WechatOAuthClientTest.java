package com.dreamspace.user.auth;

import static com.dreamspace.user.auth.WechatOAuthClient.*;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class WechatOAuthClientTest {
  private static final String APP = "wx1111111111111111";
  private static final String CALLBACK = "https://example.test/api/user/auth/wechat/callback";
  private static final String STATE = "abcd".repeat(8);
  private final ObjectMapper mapper = new ObjectMapper();

  @Test void onlyTheTwoFixedAuthorizationFlowsAreOffered() {
    String web = authorizationUrl(Channel.WEBSITE,APP,CALLBACK,STATE,true);
    assertEquals("https://open.weixin.qq.com/connect/qrconnect?appid="+APP
        +"&redirect_uri=https%3A%2F%2Fexample.test%2Fapi%2Fuser%2Fauth%2Fwechat%2Fcallback"
        +"&response_type=code&scope=snsapi_login&state="+STATE+"&lang=en#wechat_redirect",web);
    String service = authorizationUrl(Channel.SERVICE,APP,CALLBACK,STATE,true);
    assertEquals(web.replace("qrconnect","oauth2/authorize").replace("snsapi_login","snsapi_userinfo")
        .replace("&lang=en",""),service);
    assertFalse(authorizationUrl(Channel.WEBSITE,APP,CALLBACK,STATE,false).contains("&lang="));
  }

  @Test void serverEncodesParametersAndKeepsOnlyTheTwoIdentifiers() {
    var target = new AtomicReference<URI>();
    var client = new WechatOAuthClient(mapper,uri -> {
      target.set(uri);
      return """
        {"access_token":"token","refresh_token":"refresh","openid":"app_user-1","unionid":"both-1","nickname":"ignored"}
        """.getBytes(StandardCharsets.UTF_8);
    });
    var identity = client.identify(APP,"test&+secret","Code-001");
    assertEquals("https://api.weixin.qq.com/sns/oauth2/access_token?appid="+APP
        +"&secret=test%26%2Bsecret&code=Code-001&grant_type=authorization_code",target.get().toString());
    assertEquals("app_user-1",identity.openId());
    assertEquals("both-1",identity.unionId());
    assertEquals("Subject[redacted]",identity.toString());
    var withoutUnion = new WechatOAuthClient(mapper,uri ->
        "{\"access_token\":\"value\",\"openid\":\"only_open_id\"}".getBytes(StandardCharsets.UTF_8));
    assertNull(withoutUnion.identify(APP,"fixture","ok").unionId());
  }

  @Test void invalidCodesNeverReachTransport() {
    var client = new WechatOAuthClient(mapper,uri -> fail("unexpected exchange"));
    for (String code : List.of("", "a b", "code&secret=other", "a".repeat(513), "a\n", "bad#fragment"))
      assertThrows(Unavailable.class,()->client.identify(APP,"fixture",code));
  }

  @Test void ambiguousIdentityResponsesNeverSelectTheFirstOrLastAccount() {
    var sharedConfig = mapper.getDeserializationConfig();
    String good = "{\"access_token\":\"x\",\"openid\":\"first\"}";
    for (String response : List.of(
        "{\"access_token\":\"x\",\"openid\":\"first\",\"openid\":\"another\"}",
        "{\"access_token\":\"x\",\"openid\":\"first\",\"unionid\":\"one\",\"unionid\":\"two\"}",
        good + " {\"errcode\":40029}",good + " extra")) {
      var client = new WechatOAuthClient(mapper,uri -> response.getBytes(StandardCharsets.UTF_8));
      var failure = assertThrows(Unavailable.class,()->client.identify(APP,"sample","sample"));
      assertNull(failure.getMessage());
      assertNull(failure.getCause());
    }
    // The provider's single-response rule must not change the shared application mapper.
    assertSame(sharedConfig,mapper.getDeserializationConfig());
  }

  @Test void invalidResponsesCannotYieldAnIdentityOrDiscloseTransportDetails() {
    for (String result : List.of("", "[]", "<html>upstream</html>", "a".repeat(17000),
        "{\"access_token\":\"x\",\"errcode\":40029,\"openid\":\"open\"}",
        "{\"openid\":\"open\"}", "{\"access_token\":\"x\",\"openid\":1}",
        "{\"access_token\":\"x\",\"openid\":\"wrong:value\"}",
        "{\"access_token\":\"x\",\"openid\":\"valid\",\"unionid\":false}")) {
      var client = new WechatOAuthClient(mapper,uri->result.getBytes(StandardCharsets.UTF_8));
      var failure = assertThrows(Unavailable.class,()->client.identify(APP,"sample","sample"));
      assertNull(failure.getCause());
      assertNull(failure.getMessage());
    }
    var broken = new WechatOAuthClient(mapper,uri -> { throw new IOException(uri.toString()); });
    var error = assertThrows(Unavailable.class,()->broken.identify(APP,"sample","sample"));
    assertFalse(error.toString().contains("sample"));
    assertNull(error.getCause());
  }
}
