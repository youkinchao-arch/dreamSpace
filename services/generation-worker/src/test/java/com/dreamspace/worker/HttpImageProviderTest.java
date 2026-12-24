package com.dreamspace.worker;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpHeaders;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;

/** In-memory transport boundary tests. No real provider, sockets, or paid generation. */
class HttpImageProviderTest {
  private static final String VALID_PNG_B64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=";
  private static final byte[] VALID_PNG = Base64.getDecoder().decode(VALID_PNG_B64);
  private final HttpClient client = mock(HttpClient.class);
  private final HttpImageProvider provider = new HttpImageProvider(new ObjectMapper(), client);
  private final ImageProvider.Request request = new ImageProvider.Request("test prompt", "1:1", "2K", 2);
  private final List<HttpRequest> sent = new ArrayList<>();
  private String body = "{\"data\":[{\"b64_json\":\"" + VALID_PNG_B64 + "\"}]}";
  private int status = 200, downloadStatus = 200;
  private byte[] download = VALID_PNG.clone();
  private Exception downloadFailure;
  private int downloadRedirects;
  private HttpHeaders generationHeaders = HttpHeaders.of(java.util.Map.of(), (name, value) -> true);

  @BeforeEach void setup() throws Exception {
    when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
      HttpRequest req = call.getArgument(0);
      sent.add(req);
      if (req.method().equals("POST")) return response(status, body, generationHeaders);
      if (downloadFailure != null) throw downloadFailure;
      if (downloadRedirects > 0) {
        downloadRedirects--;
        return response(302, download, HttpHeaders.of(java.util.Map.of("Location", List.of("/signed/result.png")), (name, value) -> true));
      }
      return response(downloadStatus, download);
    });
  }

  @Test void onlyRecognizableHtmlIsImmediatelyEligibleAndBodyIsNeverExposed() throws Exception {
    generationHeaders = HttpHeaders.of(java.util.Map.of("Content-Type",List.of("Text/HTML; charset=utf-8")), (k,v)->true);
    body="  <!DOCTYPE html><html>private gateway diagnostics</html>";
    var html=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->provider.generate(endpoint("openai_images","test-secret"),request));
    assertEquals("invalid_html",html.diagnostic());
    assertEquals(200,html.httpStatus());
    body="{broken";
    var json=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->provider.generate(endpoint("openai_images","test-secret"),request));
    assertNotEquals("invalid_html",json.diagnostic());
  }

  @Test void base64ResultIsDecodedWithOneAuthenticatedGenerationRequest() throws Exception {
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertArrayEquals(VALID_PNG, result.images().getFirst().bytes());
    assertEquals(200, result.httpStatus());
    assertNull(result.upstreamRequestId());
    assertEquals(1, sent.size());
    assertEquals("https://provider.example/v1/images/generations", sent.getFirst().uri().toString());
    assertEquals("Bearer test-secret", sent.getFirst().headers().firstValue("Authorization").orElseThrow());
  }

  @Test void logicalTaskIdempotencyKeyIsSentOnGenerationRequest() throws Exception {
    var keyed = new ImageProvider.Request("test prompt", "1:1", "2K", 2, "task-key-123");
    provider.generate(endpoint("openai_images", "test-secret"), keyed);
    assertEquals("task-key-123", sent.getFirst().headers().firstValue("Idempotency-Key").orElseThrow());
  }

  @Test void non2xxProviderErrorKeepsResponseRequestId() {
    status = 400;
    generationHeaders = HttpHeaders.of(java.util.Map.of("x-request-id", List.of("req-error-400")), (name, value) -> true);
    var failure = assertThrows(HttpImageProvider.ProviderException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertEquals(400, failure.status);
    assertEquals("req-error-400", failure.requestId());
  }


  @Test void successfulResponsePersistsUpstreamRequestIdAndImageCount() throws Exception {
    generationHeaders = HttpHeaders.of(java.util.Map.of("x-request-id", List.of("req-success-123")), (name, value) -> true);
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertEquals("req-success-123", result.upstreamRequestId());
    assertEquals(1, result.images().size());
    assertEquals(1, result.upstreamImageCount());
  }

  @Test void fourReturnedImagesAreAllDecodedAndCounted() throws Exception {
    body = "{\"data\":[{\"b64_json\":\"" + VALID_PNG_B64 + "\"},{\"b64_json\":\"" + VALID_PNG_B64 + "\"},{\"b64_json\":\"" + VALID_PNG_B64 + "\"},{\"b64_json\":\"" + VALID_PNG_B64 + "\"}]}";
    var result = provider.generate(endpoint("openai_images", "test-secret"),
        new ImageProvider.Request("test prompt", "9:16", "4K", 4));
    assertEquals(4, result.images().size());
    assertEquals(4, result.upstreamImageCount());
    assertNull(result.retrievalDiagnostic());
    assertEquals(1, sent.size());
  }

  @Test void malformedItemKeepsOtherReturnedImagesAsAuditablePartialResult() throws Exception {
    body = "{\"data\":[{\"b64_json\":\"" + VALID_PNG_B64 + "\"},{\"b64_json\":\"" + VALID_PNG_B64 + "\"},{},{\"b64_json\":\"" + VALID_PNG_B64 + "\"}]}";
    var result = provider.generate(endpoint("openai_images", "test-secret"),
        new ImageProvider.Request("test prompt", "9:16", "4K", 4));
    assertEquals(3, result.images().size());
    assertEquals(4, result.upstreamImageCount());
    assertTrue(result.retrievalDiagnostic().contains("retrieved_3_of_4"));
    assertTrue(result.retrievalDiagnostic().contains("item_missing_b64_json_and_url"));
  }

  @Test void signedImageDownloadNeverReceivesProviderCredential() throws Exception {
    body = "{\"data\":[{\"url\":\"https://images.example/result.png?signature=private\"}]}";
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertArrayEquals(download, result.images().getFirst().bytes());
    assertEquals(2, sent.size());
    assertEquals("GET", sent.getLast().method());
    assertTrue(sent.getLast().headers().firstValue("Authorization").isEmpty());
  }

  @ParameterizedTest @NullSource @ValueSource(strings = {"", "custom", "unknown"})
  void unimplementedProtocolNeverSendsNetworkRequest(String protocol) {
    assertThrows(IllegalStateException.class, () -> provider.generate(endpoint(protocol, "test-secret"), request));
    assertTrue(sent.isEmpty());
  }

  @ParameterizedTest @ValueSource(strings = {"", "   "})
  void emptyBase64FallsBackToGatewayImageUrl(String base64) throws Exception {
    body = new ObjectMapper().writeValueAsString(java.util.Map.of("data", List.of(
        java.util.Map.of("b64_json", base64, "url", "https://images.example/result.png", "revised_prompt", ""))));
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertArrayEquals(download, result.images().getFirst().bytes());
    assertEquals(200, result.httpStatus());
    assertEquals(2, sent.size());
    assertEquals("GET", sent.getLast().method());
    assertTrue(sent.getLast().headers().firstValue("Authorization").isEmpty());
  }

  @Test void signedImageDownloadFollowsGatewayRedirectWithoutProviderCredential() throws Exception {
    body = "{\"data\":[{\"url\":\"https://images.example/redirect\"}]}";
    downloadRedirects = 1;
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertArrayEquals(download, result.images().getFirst().bytes());
    assertEquals(3, sent.size());
    assertEquals("https://images.example/redirect", sent.get(1).uri().toString());
    assertEquals("https://images.example/signed/result.png", sent.get(2).uri().toString());
    assertTrue(sent.get(1).headers().firstValue("Authorization").isEmpty());
    assertTrue(sent.get(2).headers().firstValue("Authorization").isEmpty());
  }

  @Test void emptyBase64FallsBackToInlineImageWithoutAnotherRequest() throws Exception {
    body = "{\"data\":[{\"b64_json\":\"\",\"url\":\"data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=\"}]}";
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertArrayEquals(VALID_PNG, result.images().getFirst().bytes());
    assertEquals("image/png", result.images().getFirst().contentType());
    assertEquals(1, sent.size());
  }

  @Test void xaiCompatibleProtocolUsesAspectRatioAndSameResultContract() throws Exception {
    var result = provider.generate(endpoint("xai_images", "test-secret"), request);
    assertArrayEquals(VALID_PNG, result.images().getFirst().bytes());
    assertEquals("https://provider.example/v1/images/generations", sent.getFirst().uri().toString());
    var payload = provider.payload("xai_images", endpoint("xai_images", "test-secret"), request);
    assertEquals("1:1", payload.get("aspect_ratio"));
    assertEquals("2k", payload.get("resolution"));
    assertEquals(2, payload.get("n"));
    assertFalse(payload.containsKey("size"));
  }

  @Test void fourKIsPassedThroughToProviderWithoutSilentDowngrade() {
    var fourK = new ImageProvider.Request("prompt", "1:1", "4K", 1);
    assertEquals("2880x2880", provider.payload("openai_images", endpoint("openai_images", "s"), fourK).get("size"));
    assertEquals("4k", provider.payload("xai_images", endpoint("xai_images", "s"), fourK).get("resolution"));
  }

  @ParameterizedTest
  @CsvSource({"1:1,2K,2048x2048", "16:9,4K,3840x2160", "9:16,4K,2160x3840",
      "3:2,2K,2048x1360", "2:3,2K,1360x2048", "4:3,4K,3312x2480",
      "3:4,4K,2480x3312", "21:9,2K,2048x880",
      "4:5,2K,1600x2000", "4:5,4K,2560x3200", "智能,4K,auto"})
  void requestedRatioResolutionAndCountReachSerializedHttpBody(String ratio, String resolution, String size) throws Exception {
    provider.generate(endpoint("openai_images", "test-secret"), new ImageProvider.Request("test prompt", ratio, resolution, 4));
    var body = new ObjectMapper().readTree(sentBody());
    assertEquals(size, body.path("size").asText());
    assertEquals(4, body.path("n").asInt());
    assertEquals("test prompt", body.path("prompt").asText());
  }

  private byte[] sentBody() {
    var bytes = new java.io.ByteArrayOutputStream();
    sent.getFirst().bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
      public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
      public void onNext(java.nio.ByteBuffer buffer) { byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk); }
      public void onError(Throwable error) { fail(error); }
      public void onComplete() {}
    });
    return bytes.toByteArray();
  }

  @Test void editSendsUtf8PromptAndUnmodifiedBinaryAsMultipartNotTextGeneration() throws Exception {
    String prompt = "保留雪山与木屋构图，\n改成极光夜景 🌌";
    var edit = new ImageProvider.Request(prompt, "智能", "2K", 1, "edit-key",
        "auto", "medium", "png", null, "opaque", new ImageProvider.ReferenceImage(VALID_PNG, "image/png"));
    provider.generate(endpoint("openai_images", "test-secret"), edit);
    assertEquals(1, sent.size());
    var http = sent.getFirst();
    assertEquals("https://provider.example/v1/images/edits", http.uri().toString());
    assertEquals("edit-key", http.headers().firstValue("Idempotency-Key").orElseThrow());
    String type = http.headers().firstValue("Content-Type").orElseThrow();
    assertTrue(type.startsWith("multipart/form-data; boundary="));
    String boundary = type.substring(type.indexOf("boundary=") + 9);
    byte[] wire = sentBody();
    String text = new String(wire, java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(text.contains("name=\"prompt\"\r\n\r\n" + prompt + "\r\n--" + boundary));
    assertTrue(text.contains("name=\"size\"\r\n\r\nauto\r\n"));
    assertTrue(text.contains("name=\"quality\"\r\n\r\nmedium\r\n"));
    assertTrue(text.contains("name=\"image\"; filename=\"reference.png\"\r\nContent-Type: image/png\r\n\r\n"));
    assertFalse(text.contains("output_compression"));
    byte[] ending = ("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    int end = wire.length - ending.length;
    assertArrayEquals(ending, java.util.Arrays.copyOfRange(wire, end, wire.length));
    assertArrayEquals(VALID_PNG, java.util.Arrays.copyOfRange(wire, end - VALID_PNG.length, end));
  }

  @Test void unsupportedReferenceNeverFallsBackToPlainGeneration() {
    var edit = new ImageProvider.Request("只改光线", "智能", "2K", 1, "edit-key",
        "auto", "medium", "jpeg", 100, "opaque", new ImageProvider.ReferenceImage(VALID_PNG, "image/png"));
    assertThrows(IllegalStateException.class, () -> provider.generate(endpoint("xai_images", "test-secret"), edit));
    assertTrue(sent.isEmpty());
  }

  @ParameterizedTest @NullSource @ValueSource(strings = {"", "  "})
  void missingCredentialNeverSendsNetworkRequest(String secret) {
    assertThrows(IllegalStateException.class, () -> provider.generate(endpoint("openai_images", secret), request));
    assertTrue(sent.isEmpty());
  }

  @ParameterizedTest @ValueSource(strings = {
      "", "null", "{invalid-private-prompt", "{}", "{\"data\":[]}", "{\"data\":{\"b64_json\":\"AQID\"}}",
      "{\"data\":[{}]}", "{\"data\":[{\"b64_json\":null}]}", "{\"data\":[{\"b64_json\":\"\"}]}",
      "{\"data\":[{\"b64_json\":\"private%%\"}]}", "{\"data\":[{},{},{}]}"
  })
  void invalidResultIsSanitizedAndDoesNotQualifyForRegeneration(String invalid) {
    body = invalid;
    var error = assertThrows(HttpImageProvider.ResultRetrievalException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertNull(error.getCause());
    assertEquals("Image provider result retrieval failed", error.getMessage());
    assertEquals(200, error.httpStatus());
    assertFalse(GenerationTaskConsumer.canFailOver(error));
    assertEquals(1, sent.size());
  }

  @ParameterizedTest @ValueSource(ints = {302, 403, 404, 429, 500, 503})
  void downloadHttpErrorIsNotAGenerationHttpError(int code) {
    body = "{\"data\":[{\"url\":\"https://images.example/private.png\"}]}";
    downloadStatus = code;
    var error = assertThrows(HttpImageProvider.ResultRetrievalException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertFalse(GenerationTaskConsumer.canFailOver(error));
  }

  @Test void downloadNetworkFailureDoesNotQualifyForRegeneration() {
    body = "{\"data\":[{\"url\":\"https://images.example/private.png\"}]}";
    downloadFailure = new IOException("private-signed-url");
    var error = assertThrows(HttpImageProvider.ResultRetrievalException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertFalse(GenerationTaskConsumer.canFailOver(error));
    assertNull(error.getCause());
  }


  @Test void explicitUpstreamErrorInSuccessfulHttpResponseQualifiesForFailoverAndIsSanitized() {
    body = "{\"error\":{\"code\":\"content_policy_violation\",\"message\":\"private-prompt test-secret\",\"request_id\":\"req-123\"}}";
    var error = assertThrows(HttpImageProvider.UpstreamErrorException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertEquals(200, error.status);
    assertTrue(error.getMessage().contains("upstream_error_2xx"));
    assertTrue(error.getMessage().contains("code=content_policy_violation"));
    assertTrue(error.getMessage().contains("request_id=req-123"));
    assertTrue(error.getMessage().contains("message_sha256="));
    assertFalse(error.getMessage().contains("private-prompt"));
    assertFalse(error.getMessage().contains("test-secret"));
    assertTrue(GenerationTaskConsumer.canFailOver(error));
  }

  @Test void upstreamErrorClassificationKeepsReasonWithoutRawProviderMessage() {
    body = "{\"error\":{\"type\":\"upstream_error\",\"message\":\"Upstream access forbidden, please contact administrator\"}}";
    var forbidden = assertThrows(HttpImageProvider.UpstreamErrorException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertTrue(forbidden.getMessage().contains("reason=upstream_access_forbidden"));
    body = "{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"Your prompt was rejected by content moderation\"}}";
    var moderation = assertThrows(HttpImageProvider.UpstreamErrorException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertTrue(moderation.getMessage().contains("reason=content_moderation_rejected"));
    assertFalse(moderation.getMessage().contains("prompt was rejected"));
  }

  @Test void http400ModerationRejectionKeepsReasonWithoutRawProviderMessage() {
    status = 400;
    body = "{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"Your prompt or reference material was rejected by content moderation. Please revise it.\"}}";
    var moderation = assertThrows(HttpImageProvider.ProviderException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertEquals(400, moderation.status);
    assertTrue(moderation.getMessage().contains("invalid_request_error"));
    assertTrue(moderation.getMessage().contains("reason=content_moderation_rejected"));
    assertFalse(moderation.getMessage().contains("reference material"));
    assertTrue(GenerationTaskConsumer.canFailOver(moderation));
  }

  @Test void missingDataWithoutExplicitErrorRemainsNonRetryable() {
    body = "{\"message\":\"private-prompt test-secret\"}";
    var error = assertThrows(HttpImageProvider.ResultRetrievalException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertEquals(200, error.httpStatus());
    assertTrue(error.diagnostic().contains("response_shape:data_missing"));
    assertTrue(error.diagnostic().contains("root_fields=message"));
    assertFalse(error.diagnostic().contains("private-prompt"));
    assertFalse(GenerationTaskConsumer.canFailOver(error));
  }

  @ParameterizedTest @ValueSource(ints = {403, 404, 429, 500})
  void failedImageDownloadRecordsOnlyStageAndStatus(int code) {
    body = "{\"data\":[{\"url\":\"https://images.example/private-signed-url.png\"}]}";
    downloadStatus = code;
    var error = assertThrows(HttpImageProvider.ResultRetrievalException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertEquals(200, error.httpStatus(), "generation call itself returned HTTP 200");
    assertTrue(error.diagnostic().contains("image_download_http_" + code));
    assertFalse(error.diagnostic().contains("private-signed-url"));
    assertFalse(error.diagnostic().contains("test-secret"));
  }

  @Test void interruptedDownloadRetainsInterruptionSignal() {
    body = "{\"data\":[{\"url\":\"https://images.example/private.png\"}]}";
    downloadFailure = new InterruptedException();
    assertThrows(InterruptedException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
  }

  @Test void emptyDownloadIsNotAnImageResult() {
    body = "{\"data\":[{\"url\":\"https://images.example/private.png\"}]}";
    download = new byte[0];
    assertThrows(HttpImageProvider.ResultRetrievalException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
  }

  @ParameterizedTest @ValueSource(ints = {400, 401, 429, 500, 503})
  void generationHttpStatusRetainsSafeDiagnosticWithoutPrivateBody(int code) {
    status = code;
    body = "test-secret private-prompt";
    var error = assertThrows(HttpImageProvider.ProviderException.class,
        () -> provider.generate(endpoint("openai_images", "test-secret"), request));
    assertEquals(code, error.status);
    assertEquals("Image provider HTTP " + code, error.getMessage());
    assertNull(error.getCause());
    assertTrue(GenerationTaskConsumer.canFailOver(error));
  }

  private ImageProvider.Endpoint endpoint(String protocol, String secret) {
    return new ImageProvider.Endpoint("test", "primary", "test-provider", protocol,
        "https://provider.example/v1/", secret, "test-model", 1000);
  }

  @SuppressWarnings("unchecked") private <T> HttpResponse<T> response(int status, T body) {
    return response(status, body, HttpHeaders.of(java.util.Map.of(), (name, value) -> true));
  }

  @SuppressWarnings("unchecked") private <T> HttpResponse<T> response(int status, T body, HttpHeaders headers) {
    HttpResponse<T> response = mock(HttpResponse.class);
    when(response.statusCode()).thenReturn(status);
    when(response.body()).thenReturn(body);
    when(response.headers()).thenReturn(headers);
    return response;
  }
}
