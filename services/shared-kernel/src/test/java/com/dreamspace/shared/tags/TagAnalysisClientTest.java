package com.dreamspace.shared.tags;

import static org.junit.jupiter.api.Assertions.*;

import com.dreamspace.shared.security.CredentialCipher;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class TagAnalysisClientTest {
  private static byte[] reply(String content) throws Exception {
    return new ObjectMapper().writeValueAsBytes(Map.of("choices",List.of(Map.of("message",Map.of("content",content)))));
  }

  @Test void resolvesConfiguredBaseOrCompletePathExactlyOnce() {
    for (String suffix : List.of("", "/", "/v1", "/v1/", "/v1/chat/completions/"))
      assertEquals("https://example.test/v1/chat/completions", TagAnalysisClient.endpoint("https://example.test"+suffix).toString());
    assertEquals("/proxy/v1/chat/completions", TagAnalysisClient.endpoint("https://example.test/proxy/v1").getPath());
    for (String invalid : List.of("https://example.test?key=a", "https://name@example.test", "file:///etc", "not a url"))
      assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.endpoint(invalid));
  }

  @Test void retainsOriginalLanguageAndOrderSkipsBlanksInvalidOrDuplicateLabelsAndCapsAtFive() throws Exception {
    var tags = TagAnalysisClient.parse(reply("""
        ```json
        {"tags":[" #猫咪 ", "", "猫咪", "Film", "film", null, "https://example.test", "<b>标签</b>",
          "海边日落", "暖色调", "浮世绘", "第六个"]}
        ```
        """));
    assertEquals(List.of("猫咪","Film","海边日落","暖色调","浮世绘"), tags);
    assertEquals(List.of("一","二","三"), TagAnalysisClient.parse(reply("[\"一\",\"二\",\"三\"]")));
  }

  @Test void invalidOrShortResultsDoNotFabricateTagsOrLeakText() {
    for (String bad : List.of("untrusted","[]","[\"a\",\"A\",\"b\"]", "{\"tags\":\"text\"}", "null",
        "{\"tags\":[1,2,3]}", "[\"1\",\"2\",\"3\"] unexpected")) {
      var error = assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(reply(bad)));
      assertEquals(TagAnalysisClient.Error.FORMAT, error.error);
      assertFalse(error.toString().contains("untrusted"));
    }
  }

  @Test void categorizesProviderErrorsWithoutReturningProviderText() {
    for (var entry : Map.of("insufficient_quota",TagAnalysisClient.Error.BALANCE,
        "model_not_found", TagAnalysisClient.Error.ENDPOINT,
        "only /responses supported", TagAnalysisClient.Error.PROTOCOL,
        "invalid_api_key", TagAnalysisClient.Error.AUTH).entrySet()) {
      String raw = "{\"error\":{\"message\":\""+entry.getKey()+" api-private-value\"}}";
      var error = TagAnalysisClient.classify(400,raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      assertEquals(entry.getValue(),error);
      assertFalse(error.message.contains("api-private-value"));
      assertFalse(error.retryable);
    }
  }

  @Test void neverFollowsRedirectsAndBoundsDownloadTimeAndSize() throws Exception {
    var calls = new AtomicInteger();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    server.createContext("/", exchange -> {
      try (exchange) {
        calls.incrementAndGet();
        exchange.getRequestBody().readAllBytes();
        switch (exchange.getRequestURI().getPath().split("/")[1]) {
          case "redirect" -> { exchange.getResponseHeaders().add("Location","/other"); exchange.sendResponseHeaders(307,-1); }
          case "large" -> { exchange.sendResponseHeaders(200,0); exchange.getResponseBody().write(new byte[150000]); }
          case "slow" -> {
            exchange.sendResponseHeaders(200,0); exchange.getResponseBody().flush();
            try { Thread.sleep(1500); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
          }
          default -> exchange.sendResponseHeaders(401,-1);
        }
      }
    });
    server.start();
    var cipher = new CredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
    var client = new TagAnalysisClient(cipher);
    String url = "http://127.0.0.1:"+server.getAddress().getPort()+"/";
    String key = cipher.encrypt("test-only");
    try {
      for (String path : List.of("redirect","large","other","slow")) {
        var failure = assertThrows(TagAnalysisClient.Failure.class,
            () -> client.analyze(url+path, "example",key,path.equals("slow") ? 500 : 3000,"private-input"));
        assertFalse(failure.toString().contains("test-only"));
        if (path.equals("redirect")) assertTrue(failure.getMessage().contains("HTTP 307"));
        if (path.equals("slow")) assertEquals(TagAnalysisClient.Error.TIMEOUT, failure.error);
        if (path.equals("other")) assertEquals(TagAnalysisClient.Error.AUTH, failure.error);
      }
      assertEquals(4,calls.get());
    } finally { server.stop(0); }
  }
}
