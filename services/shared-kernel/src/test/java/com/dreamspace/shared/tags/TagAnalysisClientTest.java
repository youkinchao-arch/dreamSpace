package com.dreamspace.shared.tags;

import static org.junit.jupiter.api.Assertions.*;
import static com.dreamspace.shared.tags.TagAnalysisProtocol.CHAT;
import static com.dreamspace.shared.tags.TagAnalysisProtocol.RESPONSES;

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
      assertEquals("https://example.test/v1/chat/completions", CHAT.endpoint("https://example.test"+suffix).toString());
    assertEquals("/proxy/v1/chat/completions", CHAT.endpoint("https://example.test/proxy/v1").getPath());
    for (String suffix : List.of("", "/", "/v1", "/v1/", "/v1/responses/"))
      assertEquals("https://example.test/v1/responses", RESPONSES.endpoint("https://example.test"+suffix).toString());
    assertEquals("/proxy/v1/responses", RESPONSES.endpoint("https://example.test/proxy/v1/").getPath());
    assertThrows(IllegalArgumentException.class, () -> RESPONSES.endpoint("https://example.test/v1/chat/completions/"));
    assertThrows(IllegalArgumentException.class, () -> CHAT.endpoint("https://example.test/v1/responses"));
    for (String invalid : List.of("https://example.test?key=a", "https://name@example.test", "file:///etc", "not a url"))
      for (var protocol : TagAnalysisProtocol.values())
        assertThrows(IllegalArgumentException.class, () -> protocol.endpoint(invalid));
  }

  @Test void retainsOriginalLanguageAndOrderSkipsBlanksInvalidOrDuplicateLabelsAndCapsAtFive() throws Exception {
    var tags = TagAnalysisClient.parse(CHAT, reply("""
        ```json
        {"tags":[" #猫咪 ", "", "猫咪", "Film", "film", null, "https://example.test", "<b>标签</b>",
          "海边日落", "暖色调", "浮世绘", "第六个"]}
        ```
        """));
    assertEquals(List.of("猫咪","Film","海边日落","暖色调","浮世绘"), tags.tags());
    assertNull(tags.title());
    assertEquals(List.of("一","二","三"), TagAnalysisClient.parse(CHAT, reply("[\"一\",\"二\",\"三\"]")).tags());
  }

  @Test void acceptsOneTrimmedChineseTitleOfAtMostFifteenCodePointsOnBothProtocols() throws Exception {
    var mapper = new ObjectMapper();
    var labels = List.of("雪峰","日落","侧光");
    for (String title : List.of("日照金山","山中的第一缕光","冬季 · 绝美雪峰","山".repeat(14)+"𠮷")) {
      String content = mapper.writeValueAsString(Map.of("title","  "+title+"  ","tags",labels));
      var chat = TagAnalysisClient.parse(CHAT,reply(content));
      assertEquals(title,chat.title());
      assertEquals(labels,chat.tags());
      assertEquals(chat,TagAnalysisClient.parse(RESPONSES,mapper.writeValueAsBytes(Map.of("output_text",content))));
    }
  }

  @Test void absentUnsafeOrOverlongTitlesNeverDiscardGoodTagsButBadTagsStillFail() throws Exception {
    var mapper = new ObjectMapper();
    var labels = List.of("溪水","初春","水彩");
    for (Object title : List.of("", "　", "abc", "标题\n换行", "#山谷", "山".repeat(16), "联系12345678901",
        "山<script>", "小溪\u0000", "网址https://a.cn", "湖\u202e畔", 123, List.of("山川"))) {
      String content = mapper.writeValueAsString(Map.of("title",title,"tags",labels));
      var result = TagAnalysisClient.parse(CHAT,reply(content));
      assertNull(result.title(),title.toString());
      assertEquals(labels,result.tags());
    }
    assertNull(TagAnalysisClient.parse(CHAT,reply("{\"title\":null,\"tags\":[\"a\",\"b\",\"c\"]}")).title());
    assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(CHAT,reply("{\"title\":\"山海\",\"tags\":[]}")));
  }

  @Test void invalidOrShortResultsDoNotFabricateTagsOrLeakText() {
    for (String bad : List.of("untrusted","[]","[\"a\",\"A\",\"b\"]", "{\"tags\":\"text\"}", "null",
        "{\"tags\":[1,2,3]}", "[\"1\",\"2\",\"3\"] unexpected")) {
      var error = assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(CHAT, reply(bad)));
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

  @Test void responsesOnlyUsesCompletedAssistantTextAndSharesLabelRules() throws Exception {
    var mapper = new ObjectMapper();
    var response = Map.of("status", "completed", "output", List.of(
        Map.of("type", "reasoning", "summary", List.of("private")),
        Map.of("type", "function_call", "arguments", "ignore"),
        Map.of("type", "message", "role", "user", "content", List.of(Map.of("type", "output_text", "text", "ignore"))),
        Map.of("type", "message", "status", "completed", "role", "assistant", "content", List.of(
            Map.of("type", "output_text", "text", "{\"tags\":[\"#花园\",\"Art\",\"art\","),
            Map.of("type", "output_text", "text", "\"日出\",\"清新\",\"写实\",\"第六个\"]}")))));
    var bytes = mapper.writeValueAsBytes(response);
    assertEquals(List.of("花园", "Art", "日出", "清新", "写实"), TagAnalysisClient.parse(RESPONSES, bytes).tags());
    assertEquals(List.of("春","夏","秋"), TagAnalysisClient.parse(RESPONSES,
        mapper.writeValueAsBytes(Map.of("output_text","[\"春\",\"夏\",\"秋\"]"))).tags());
    assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(CHAT, bytes));
    assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(RESPONSES, reply("[\"a\",\"b\",\"c\"]")));
  }

  @Test void incompleteOrRefusedResponsesNeverSupplyTags() throws Exception {
    var mapper = new ObjectMapper();
    String text = "[\"a\",\"b\",\"c\"]";
    for (String status : List.of("incomplete","in_progress","queued","cancelled","failed")) {
      assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(RESPONSES,
          mapper.writeValueAsBytes(Map.of("status",status,"output_text",text))));
    }
    for (var part : List.of(Map.of("type","refusal","refusal","private provider text"),
        Map.of("type","input_text","text",text), Map.of("type","output_text","text","[\"a\",\"b\"]"))) {
      var body = mapper.writeValueAsBytes(Map.of("output_text",text,"output",List.of(
          Map.of("type","message","role","assistant","content",List.of(part)))));
      var failure = assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(RESPONSES, body));
      assertFalse(failure.toString().contains("private provider text"));
      if ("refusal".equals(part.get("type"))) {
        assertEquals(TagAnalysisClient.Error.REFUSAL,failure.error);
        assertFalse(failure.error.retryable);
      }
    }
  }

  @Test void disabledInterfaceAndRestrictedClientAreSpecificNonRetryableFailures() throws Exception {
    var mapper = new ObjectMapper();
    for (var entry : Map.of("chat_completions_disabled",TagAnalysisClient.Error.CHAT_DISABLED,
        "responses_disabled",TagAnalysisClient.Error.RESPONSES_DISABLED,
        "client_not_allowed",TagAnalysisClient.Error.CLIENT_NOT_ALLOWED).entrySet()) {
      var bytes = mapper.writeValueAsBytes(Map.of("error",Map.of("code",entry.getKey(),"message","do-not-expose")));
      var error = TagAnalysisClient.classify(entry.getKey().equals("client_not_allowed") ? 403 : 400, bytes);
      assertEquals(entry.getValue(),error);
      assertEquals(error,TagAnalysisClient.classify(422,bytes));
      assertEquals(error,TagAnalysisClient.classify(405,mapper.writeValueAsBytes(Map.of("code",entry.getKey()))));
      assertFalse(error.retryable);
      assertFalse(error.message.contains("do-not-expose"));
      assertEquals(error,assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(RESPONSES,bytes)).error);
    }
    assertEquals(TagAnalysisClient.Error.AUTH,TagAnalysisClient.classify(403,new byte[0]));
    assertEquals(TagAnalysisClient.Error.PROTOCOL,TagAnalysisClient.classify(422,new byte[0]));
    assertTrue(TagAnalysisProtocol.find("custom").isEmpty());
    assertTrue(TagAnalysisProtocol.find(null).isEmpty());
  }

  @Test void chatRejectsExplicitRefusalsButAllowsEmptyRefusalFields() throws Exception {
    var mapper = new ObjectMapper();
    for (String refusal : List.of("", "private refusal text")) {
      var message = Map.of("content","[\"a\",\"b\",\"c\"]","refusal",refusal);
      var bytes = mapper.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",message))));
      if (refusal.isEmpty()) {
        assertEquals(List.of("a","b","c"),TagAnalysisClient.parse(CHAT,bytes).tags());
      } else {
        var failure = assertThrows(TagAnalysisClient.Failure.class, () -> TagAnalysisClient.parse(CHAT,bytes));
        assertEquals(TagAnalysisClient.Error.REFUSAL,failure.error);
        assertFalse(failure.toString().contains(refusal));
      }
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
            () -> client.analyze(CHAT, url+path, "example",key,path.equals("slow") ? 500 : 3000,"private-input"));
        assertFalse(failure.toString().contains("test-only"));
        if (path.equals("redirect")) assertTrue(failure.getMessage().contains("HTTP 307"));
        if (path.equals("slow")) assertEquals(TagAnalysisClient.Error.TIMEOUT, failure.error);
        if (path.equals("other")) assertEquals(TagAnalysisClient.Error.AUTH, failure.error);
      }
      assertEquals(4,calls.get());
    } finally { server.stop(0); }
  }
}
