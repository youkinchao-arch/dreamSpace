package com.dreamspace.shared.security;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WechatLoginOriginTest {
  @Test void alwaysUsesTheUserSiteAndFixedCallback() {
    assertEquals("https://dream.example.test/api/user/auth/wechat/callback",
        WechatLoginOrigin.callback("https://DREAM.Example.TEST:443/"));
    for (String value : List.of("https://dream.example.test", "https://example.test:8443"))
      for (String tail : List.of("", "/"))
        assertEquals(value+"/api/user/auth/wechat/callback",WechatLoginOrigin.callback(value+tail));
  }

  @Test void invalidOrUnconfiguredSiteKeepsLoginUnavailable() {
    for (String value : List.of("", " ", "example.test", "http://example.test", "//example.test",
        "https:///path", "https://example.test:0","https://example.test:70000","https://example.test:",
        "https://example.test?","https://example.test/#/profile","https://name@example.test",
        "https://example.test/other","https://example.test/%2f","https://example.test\n"))
      assertEquals("",WechatLoginOrigin.callback(value));
    assertEquals("",WechatLoginOrigin.callback(null));
  }
}
