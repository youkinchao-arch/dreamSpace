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
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.message.BasicClassicHttpResponse;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.ContentType;
import org.junit.jupiter.api.AfterEach;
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
  private Exception downloadFailure;
  private final CloseableHttpClient transport = mock(CloseableHttpClient.class);
  private final PublicImageDownloader downloads = new PublicImageDownloader(transport);
  private final HttpImageProvider provider = new HttpImageProvider(new ObjectMapper(), client, client, (uri,timeout) -> {
    if (downloadFailure != null) throw downloadFailure;
    return downloads.download(uri,timeout);
  });
  private final List<ClassicHttpRequest> fetched = new java.util.concurrent.CopyOnWriteArrayList<>();
  private final ImageProvider.Request request = new ImageProvider.Request("test prompt", "1:1", "2K", 2);
  private final List<HttpRequest> sent = new ArrayList<>();
  private String body = "{\"data\":[{\"b64_json\":\"" + VALID_PNG_B64 + "\"}]}";
  private int status = 200, downloadStatus = 200;
  private byte[] download = VALID_PNG.clone();
  private int downloadRedirects;
  private HttpHeaders generationHeaders = HttpHeaders.of(java.util.Map.of(), (name, value) -> true);

  @BeforeEach void setup() throws Exception {
    when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
      HttpRequest req = call.getArgument(0);
      sent.add(req);
      assertEquals("POST", req.method());
      return response(status, body, generationHeaders);
    });
    when(transport.executeOpen(isNull(),any(ClassicHttpRequest.class),isNull())).thenAnswer(call -> {
      ClassicHttpRequest req = call.getArgument(1);
      fetched.add(req);
      if (downloadRedirects > 0) {
        downloadRedirects--;
        var redirect = new BasicClassicHttpResponse(302);
        redirect.addHeader("Location",redirectTo);
        return redirect;
      }
      var result = new BasicClassicHttpResponse(downloadStatus);
      result.setEntity(new ByteArrayEntity(download, ContentType.IMAGE_PNG));
      return result;
    });
  }

  private String redirectTo="/signed/result.png";
  @AfterEach void close() throws IOException { downloads.close(); }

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
    assertEquals(1, sent.size());
    assertEquals(1, fetched.size());
    assertEquals("GET", fetched.getFirst().getMethod());
    assertFalse(fetched.getFirst().containsHeader("Authorization"));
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
    assertEquals(1, sent.size());
    assertEquals(1, fetched.size());
    assertEquals("GET", fetched.getFirst().getMethod());
    assertFalse(fetched.getFirst().containsHeader("Authorization"));
  }

  @Test void signedImageDownloadFollowsGatewayRedirectWithoutProviderCredential() throws Exception {
    body = "{\"data\":[{\"url\":\"https://images.example/redirect\"}]}";
    downloadRedirects = 1;
    var result = provider.generate(endpoint("openai_images", "test-secret"), request);
    assertArrayEquals(download, result.images().getFirst().bytes());
    assertEquals(1, sent.size());
    assertEquals(2, fetched.size());
    assertEquals("https://images.example/redirect", fetched.getFirst().getUri().toString());
    assertEquals("https://images.example/signed/result.png", fetched.getLast().getUri().toString());
    assertTrue(fetched.stream().allMatch(req -> "GET".equals(req.getMethod()) && !req.containsHeader("Authorization")));
  }

  @ParameterizedTest @ValueSource(strings={"http://images.example/file","https://127.0.0.1/file","https://user@images.example/file"})
  void redirectsToNonPublicOrInsecureLocationsStopBeforeTheNextRequest(String location) {
    body = "{\"data\":[{\"url\":\"https://images.example/redirect\"}]}";
    downloadRedirects=1;
    redirectTo=location;
    var error=assertThrows(HttpImageProvider.ResultRetrievalException.class,
        ()->provider.generate(endpoint("openai_images","test-secret"), request));
    assertFalse(GenerationTaskConsumer.canFailOver(error));
    assertEquals(1,sent.size());
    assertEquals(1,fetched.size());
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

  private HttpImageProvider qwen(HttpImageProvider.Download downloader) {
    var qwen = mock(HttpClient.class);
    when(qwen.sendAsync(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
      sent.add(call.getArgument(0));
      return java.util.concurrent.CompletableFuture.completedFuture(response(status,
          body.getBytes(java.nio.charset.StandardCharsets.UTF_8),generationHeaders));
    });
    return new HttpImageProvider(new ObjectMapper(), client, qwen, downloader);
  }

  private final ImageProvider.Endpoint qwenEndpoint = new ImageProvider.Endpoint("i25","primary","test-provider",
      "bailian_images","https://provider.example/compatible-mode/v1", "test-secret","qwen-image-3.0-pro",1000,"qwen_image_3");

  @ParameterizedTest @ValueSource(booleans={false,true})
  void qwenUsesJsonForTextAndReferenceWithExplicitDimensionsAndValidatesDownloadedFile(boolean reference) throws Exception {
    body="{\"data\":[{\"url\":\"https://result.example/a.png?sig=signed\"}]}";
    var downloader=mock(HttpImageProvider.Download.class);
    var uri=java.net.URI.create("https://result.example/a.png?sig=signed");
    when(downloader.get(uri,1000)).thenReturn(VALID_PNG);
    var result=qwen(downloader).generate(qwenEndpoint,new ImageProvider.Request("青色雪山","3:2","1K",2,"task-key",
        "1056x704",null,null,null,null,reference?new ImageProvider.ReferenceImage(VALID_PNG,"image/png"):null));
    assertEquals(1,sent.size());
    var http=sent.getFirst();
    assertEquals("https://provider.example/compatible-mode/v1/images/generations",http.uri().toString());
    assertEquals("application/json",http.headers().firstValue("Content-Type").orElseThrow());
    assertEquals("Bearer test-secret",http.headers().firstValue("Authorization").orElseThrow());
    assertEquals("task-key",http.headers().firstValue("Idempotency-Key").orElseThrow());
    var request=new ObjectMapper().readTree(sentBody());
    assertEquals("qwen-image-3.0-pro", request.path("model").asText());
    assertEquals("青色雪山", request.path("prompt").asText());
    assertEquals("1056x704", request.path("size").asText());
    assertEquals("url",request.path("response_format").asText());
    assertTrue(request.path("n").isInt()); assertEquals(2,request.path("n").asInt());
    assertFalse(request.has("quality")); assertFalse(request.has("output_format"));
    assertEquals(reference,request.has("image"));
    if (reference) assertEquals("data:image/png;base64,"+VALID_PNG_B64,request.path("image").asText());
    verify(downloader).get(uri,1000);
    assertEquals(1,result.upstreamImageCount()); assertEquals(1,result.images().size());
    assertTrue(result.retrievalDiagnostic().contains("failed_items=none"));
    assertEquals("image/png",result.images().getFirst().contentType());
    assertArrayEquals(VALID_PNG,result.images().getFirst().bytes());
  }

  @Test void qwenMissingOrUnretrievableRowNeverBecomesAPartialResultOrRetry() throws Exception {
    var endpointRequest=new ImageProvider.Request("画面","1:1","2K",2,"key","2048x2048",null,null,null,null,null);
    body="{\"data\":[{\"url\":\"https://result.example/a\"},{\"url\":\"https://result.example/b?sig=private\"}]}";
    var http=qwen((uri,timeout) -> {if (uri.getPath().equals("/b")) throw new IOException(uri.toString()); return VALID_PNG;});
    var failure=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->http.generate(qwenEndpoint,endpointRequest));
    assertEquals("qwen_result_download_or_format",failure.diagnostic());
    assertFalse(failure.toString().contains("private"));
    assertFalse(GenerationTaskConsumer.canFailOver(failure));
    body="{\"data\":[{},{}]}";
    assertEquals("qwen_result_url_missing",assertThrows(HttpImageProvider.ResultRetrievalException.class,
        ()->http.generate(qwenEndpoint,endpointRequest)).diagnostic());
  }

  @ParameterizedTest @CsvSource({"429,Throttling.RateQuota,true", "401,invalid_api_key,true",
      "400,InvalidParameter,false", "403,InputDataInspectionFailed,false", "502,ServiceUnavailable,false",
      "429,unknown,false"})
  void onlyExplicitTemporaryQwenRejectionCanFailOver(int status,String code,boolean retryable) {
    this.status=status;
    body="{\"error\":{\"code\":\""+code+"\",\"message\":\"user prompt and other private data\"}}";
    var request=new ImageProvider.Request("画面","1:1","2K",2,"key","2048x2048",null,null,null,null,null);
    Exception failure=assertThrows(Exception.class,()->qwen((u,t)->VALID_PNG).generate(qwenEndpoint,request));
    assertEquals(retryable,GenerationTaskConsumer.canFailOver(failure));
    assertFalse(failure.toString().contains("private data"));
    if (status==502 || code.equals("unknown")) assertInstanceOf(HttpImageProvider.ResultRetrievalException.class,failure);
    else assertInstanceOf(HttpImageProvider.PublishedRejection.class,failure);
  }

  private static byte[] samplePng(int edge) throws IOException {
    var image=new java.awt.image.BufferedImage(edge,edge,java.awt.image.BufferedImage.TYPE_INT_RGB);
    var random=new java.util.Random(61);
    for (int y=0;y<edge;y++) for (int x=0;x<edge;x++) image.setRGB(x,y,random.nextInt());
    var out=new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(image,"PNG",out);
    return out.toByteArray();
  }

  private HttpImageProvider gpt26() {
    var transport=mock(HttpClient.class);
    when(transport.sendAsync(any(HttpRequest.class),any(HttpResponse.BodyHandler.class))).thenAnswer(call -> {
      sent.add(call.getArgument(0));
      var content=new java.io.ByteArrayInputStream(body.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
        @Override public synchronized int read(byte[] b,int off,int len) { return super.read(b,off,Math.min(len,19)); }
      };
      return java.util.concurrent.CompletableFuture.completedFuture(response(status,content,generationHeaders));
    });
    return new HttpImageProvider(new ObjectMapper(),client,transport,(uri,timeout)->samplePng(14));
  }

  @ParameterizedTest @CsvSource({
      "https://provider.example,/v1/images/generations",
      "https://provider.example/proxy///,/proxy/v1/images/generations",
      "https://provider.example/proxy/v1/,/proxy/v1/images/generations",
      "https://provider.example/v1beta,/v1beta/images/generations"
  })
  void sendsToExactlyOneVersionedPath(String base,String path) throws Exception {
    var endpoint=new ImageProvider.Endpoint("i01","backup","test","openai_images",base,
        "test-secret","gpt-image-2.6-flare",3000,"gpt_image_26");
    body="{\"data\":[{\"b64_json\":\""+Base64.getEncoder().encodeToString(samplePng(90))+"\"}]}";
    gpt26().generate(endpoint,new ImageProvider.Request("city","1:1","1K",1,"key","1024x1024","auto","png",null,null,List.of(),0));
    assertEquals(List.of(path),sent.stream().map(req->req.uri().getRawPath()).toList());
  }

  @ParameterizedTest @CsvSource({"vendor.flash-3,vendor.flash-3","中文 3,%E4%B8%AD%E6%96%87%203"})
  void sendsBoundGeminiModelToVersionedPathWithProxyPrefix(String model,String encoded) throws Exception {
    var endpoint=new ImageProvider.Endpoint("custom","primary","fixture","gemini_images",
        "https://IMG.example:443/Proxy","test-secret",model,3000,"gemini_banana","I11");
    var out=new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1024,1024,1),"PNG",out);
    body="""
        {"candidates":[{"finishReason":"STOP","content":{"parts":[
          {"inlineData":{"mimeType":"image/png","data":"%s"}}]}}]}
        """.formatted(Base64.getEncoder().encodeToString(out.toByteArray()));
    var result=gpt26().generate(endpoint,new ImageProvider.Request("city","1:1","1K",1,"key","auto",null,null,null,null,List.of(),0));
    assertEquals(1,result.images().size());
    var path="/models/"+encoded+":generateContent";
    assertEquals(List.of(path),com.dreamspace.shared.images.ImageAdapter.bound("I11",model).paths());
    assertEquals(List.of("https://img.example/Proxy/v1"+path),
        sent.stream().map(req->req.uri().toString()).toList());
  }

  private ImageProvider.Endpoint gpt26(String model) {
    return new ImageProvider.Endpoint("i01","primary","test","openai_images","https://provider.example",
        "test-secret","gpt-image-2.6-"+model,3000,"gpt_image_26");
  }

  @ParameterizedTest @CsvSource({"flare,0","sunburst,1","flare,3","sunburst,10"})
  void gpt26KeepsAllOrderedSlotsWithCorrectPartNamesAndReadsFragmentedBase64(String model,int count) throws Exception {
    var refs=new ArrayList<ImageProvider.ReferenceImage>();
    for(int i=0;i<count;i++) refs.add(new ImageProvider.ReferenceImage(samplePng(16+i),"image/png"));
    byte[] png=samplePng(90);
    body="{\"data\":[{\"b64_json\":\""+Base64.getEncoder().encodeToString(png)+"\"},{\"url\":\"https://result.example/file\"}]}";
    var request=new ImageProvider.Request("山景","9:21","4K",2,"key","1632x3808","auto","png",null,null,refs,count);
    var result=gpt26().generate(gpt26(model),request);
    assertArrayEquals(png,result.images().getFirst().bytes());
    assertEquals(2,result.images().size());
    assertEquals(1,sent.size());
    assertEquals(count>0?"/v1/images/edits":"/v1/images/generations",sent.getFirst().uri().getPath());
    var wire=new String(sentBody(),java.nio.charset.StandardCharsets.ISO_8859_1);
    assertTrue(wire.contains("gpt-image-2.6-"+model));
    assertTrue(wire.contains("1632x3808"));
    assertFalse(wire.contains("test-secret"));
    int start=0;
    for (var ref:refs) {
      String field=count==1?"name=\"image\"":"name=\"image[]\"";
      int location=wire.indexOf(field,start);
      assertTrue(location>=start);
      var contents=new String(ref.bytes(),java.nio.charset.StandardCharsets.ISO_8859_1);
      int fileIndex=wire.indexOf(contents,location);
      assertTrue(fileIndex>location);
      start=fileIndex+contents.length();
    }
  }

  @ParameterizedTest @CsvSource({"I02,medium,jpeg,1K,1024","I04,auto,png,1K,1024","I05,,png,1K,1024",
      "I06,high,png,1K,1024","I07,,png,1K,1024","I08,low,png,1K,1024","I09,,png,2K,2048","I10,medium,png,2K,2048"})
  void publishedProfilesUseTheirOwnWireContract(String code,String quality,String format,String tier,int edge) throws Exception {
    var cap=com.dreamspace.shared.images.ImageAdapter.preset(code,1);
    var endpoint=new ImageProvider.Endpoint(code,"primary","test",cap.protocol(),"https://provider.example/v1",
        "test-secret",cap.model(),3000,cap.adapter());
    var image=new java.awt.image.BufferedImage(edge,edge,java.awt.image.BufferedImage.TYPE_INT_RGB);
    var out=new java.io.ByteArrayOutputStream();
    assertTrue(javax.imageio.ImageIO.write(image,format,out));
    body="{\"data\":[{\"b64_json\":\""+Base64.getEncoder().encodeToString(out.toByteArray())+"\"}]}";
    var req=new ImageProvider.Request("city","1:1",tier,1,"key",edge+"x"+edge,quality,format,null,null,List.of(),0);
    var result=gpt26().generate(endpoint,req);
    assertEquals("image/"+format,result.images().getFirst().contentType());
    var wire=new ObjectMapper().readTree(sentBody());
    assertEquals(quality==null?5:6,wire.size());
    assertEquals(quality!=null,wire.has("quality"));
    assertEquals(quality,wire.path("quality").asText(null));
    assertEquals(format,wire.path("output_format").asText());
    assertEquals(cap.model(),wire.path("model").asText());
    assertEquals(edge+"x"+edge,wire.path("size").asText());
    assertEquals(1,wire.path("n").asInt());
    assertEquals("city",wire.path("prompt").asText());
  }

  @ParameterizedTest @CsvSource({
      "grok-imagine-image,I33,默认","grok-imagine-image-2.0,I33,默认","grok-imagine-image-quality,I33,默认",
      "seedream-5.0-pro,I33,默认","seedream-5.5,I33,默认","无限制-Seedream-5-Pro,I33,默认",
      "无限制-Seedream-5-Pro-2K,I34,2K","无限制-Seedream-5.5,I33,默认","无限制-Seedream-5.5-2K,I34,2K",
      "完全无限制-Qwen-2.1,I33,默认","完全无限制-Z-Image,I33,默认"})
  void relayUsesOneOutputWithoutInventingSizeOrFormat(String model,String code,String tier) throws Exception {
    var cap=com.dreamspace.shared.images.ImageAdapter.bound(code,model);
    var endpoint=new ImageProvider.Endpoint(code,"primary","test",cap.protocol(),"https://provider.example",
        "test-secret",model,3000,cap.adapter(),code);
    var blank=new ImageProvider.Request("山景","默认",tier,1,"key","auto",null,null,null,null,List.of(),0);
    var picture=samplePng(90);
    body="{\"data\":[{\"b64_json\":\""+Base64.getEncoder().encodeToString(picture)+"\"}]}";
    assertArrayEquals(picture,gpt26().generate(endpoint,blank).images().getFirst().bytes());
    assertEquals("/v1/images/generations",sent.getFirst().uri().getPath());
    assertEquals("Bearer test-secret",sent.getFirst().headers().firstValue("Authorization").orElseThrow());
    assertTrue(sent.getFirst().headers().firstValue("x-goog-api-key").isEmpty());
    var wire=new ObjectMapper().readTree(sentBody());
    assertEquals(3,wire.size());
    assertEquals(model,wire.path("model").textValue());
    assertEquals("山景",wire.path("prompt").textValue());
    assertEquals(1,wire.path("n").intValue());
    sent.clear();
    var ref=new ImageProvider.ReferenceImage(picture,"image/png");
    var edit=new ImageProvider.Request("雨","默认",tier,1,"key","auto",null,null,null,null,ref);
    body="{\"data\":[{\"url\":\"https://result.example/file\"}]}";
    assertEquals(14,gpt26().generate(endpoint,edit).images().getFirst().width());
    assertEquals("/v1/images/edits",sent.getFirst().uri().getPath());
    String multipart=new String(sentBody(),java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(multipart.contains(model) && multipart.contains("name=\"image\"; filename=\"input-1.png\""));
    assertEquals(!model.equals("完全无限制-Z-Image"),multipart.contains("name=\"n\"\r\n\r\n1\r\n"));
    for (String field:List.of("quality","output_format","size","image[]"))
      assertFalse(multipart.contains("name=\""+field+"\""));
    var multi=new ImageProvider.Request("雨","默认",tier,2,"key","auto",null,null,null,null,List.of(),0);
    assertThrows(IllegalArgumentException.class,()->PublishedImageRequest.build(new ObjectMapper(),endpoint,multi));
    var refs=new ImageProvider.Request("雨","默认",tier,1,"key","auto",null,null,null,null,List.of(ref,ref),2);
    assertThrows(IllegalArgumentException.class,()->PublishedImageRequest.build(new ObjectMapper(),endpoint,refs));
    assertEquals(1,sent.size());
  }

  @ParameterizedTest @CsvSource({
      "image, image file too large, 参考图大小不符合上游要求",
      "image, unsupported image format, 参考图格式或解码异常",
      "prompt, prompt too long, 提示词超过上游长度限制",
      "private-field, content moderation, 上游内容审核未通过",
      "private-field, unclassified, 上游拒绝了请求参数"})
  void zImageRefusalNamesOnlyKnownFieldsAndNeverPersistsProviderText(String field,String message,String reason) throws Exception {
    var endpoint=new ImageProvider.Endpoint("I33","primary","test","openai_images","https://provider.example",
        "test-secret","完全无限制-Z-Image",3000,"relay_image","I33");
    status=400;
    body=new ObjectMapper().writeValueAsString(java.util.Map.of("error",java.util.Map.of(
        "type","invalid_request_error","param",field,"message",message+" private-text https://result.invalid/secret")));
    var ref=new ImageProvider.ReferenceImage(samplePng(25),"image/png");
    var edit=new ImageProvider.Request("云","默认","默认",1,"key","auto",null,null,null,null,ref);
    var failure=assertThrows(HttpImageProvider.PublishedRejection.class,()->gpt26().generate(endpoint,edit));
    assertFalse(GenerationTaskConsumer.canFailOver(failure));
    assertEquals(1,sent.size());
    assertEquals(reason+"（invalid_request_error"+(field.equals("private-field")?"":"，字段 "+field)+"）",failure.detail);
    assertFalse(failure.toString().contains("private"));
    assertFalse(failure.toString().contains("secret"));
  }

  @Test void wrongSizeOrMislabeledResponseIsIndeterminateAfterAcceptance() {
    var cap=com.dreamspace.shared.images.ImageAdapter.preset("I02",1);
    var endpoint=new ImageProvider.Endpoint("I02","primary","test",cap.protocol(),"https://provider.example/v1",
        "test-secret",cap.model(),3000,cap.adapter());
    for (String fmt:List.of("jpeg","webp","png")) {
      var req=new ImageProvider.Request("city","1:1","1K",1,"key","1024x1024","low",fmt,null,null,List.of(),0);
      var failure=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->gpt26().generate(endpoint,req));
      assertFalse(GenerationTaskConsumer.canFailOver(failure));
    }
    assertEquals(3,sent.size());
  }

  @Test void threeQwenImagesPreserveChunkBoundariesAndProduceRepeatablePayload() throws Exception {
    var refs=List.of(new ImageProvider.ReferenceImage(samplePng(200),"image/png"),
        new ImageProvider.ReferenceImage(samplePng(130),"image/png"),new ImageProvider.ReferenceImage(samplePng(100),"image/png"));
    assertTrue(refs.getFirst().length()>2*48*1024);
    body="{\"data\":[{\"url\":\"https://result.example/result\"}]}";
    var q=new ImageProvider.Endpoint("i26","primary","test","bailian_images","https://provider.example/v1",
        "test-secret","qwen-image-3.0",1000,"qwen_image_3");
    qwen((uri,timeout)->VALID_PNG).generate(q,new ImageProvider.Request("雪山","1:1","2K",1,"key",
        "2048x2048",null,null,null,null,refs,3));
    byte[] bytes=sentBody();
    assertEquals(bytes.length,sent.getFirst().bodyPublisher().orElseThrow().contentLength());
    assertArrayEquals(bytes,sentBody());
    var node=new ObjectMapper().readTree(bytes);
    assertEquals("qwen-image-3.0",node.path("model").asText());
    assertEquals(3,node.path("image").size());
    for(int i=0;i<3;i++) assertEquals("data:image/png;base64,"+Base64.getEncoder().encodeToString(refs.get(i).bytes()),
        node.path("image").get(i).asText());
  }

  @ParameterizedTest @CsvSource({"429,rate_limit_exceeded,true","503,ServiceUnavailable,false","400,content_policy_violation,false","429,unknown,false"})
  void gpt26OnlyRetriesExplicitTemporaryRefusal(int status,String code,boolean retry) {
    this.status=status;
    body="{\"error\":{\"code\":\""+code+"\",\"message\":\"sensitive\"}}";
    Exception failure=assertThrows(Exception.class,()->gpt26().generate(gpt26("flare"),request));
    assertFalse(failure.toString().contains("sensitive"));
    assertEquals(1,sent.size());
    assertEquals(retry,GenerationTaskConsumer.canFailOver(failure));
  }

  @Test void corruptOrExcessResultsCannotTriggerAnotherGeneration() throws Exception {
    byte[] png=samplePng(22);
    png[png.length-1]^=1;
    var bad="{\"b64_json\":\""+Base64.getEncoder().encodeToString(png)+"\"}";
    var valid="{\"url\":\"https://result.example/x\"}";
    for(String rows:List.of(bad,valid+","+valid+","+valid,"{}","{\"url\":\"bad\",\"b64_json\":\"YWJj\"}")) {
      body="{\"data\":["+rows+"]}";
      var failure=assertThrows(HttpImageProvider.ResultRetrievalException.class,()->gpt26().generate(gpt26("sunburst"),request));
      assertFalse(GenerationTaskConsumer.canFailOver(failure));
    }
    assertEquals(4,sent.size());
  }

  private ImageProvider.Endpoint endpoint(String protocol, String secret) {
    return new ImageProvider.Endpoint("test", "primary", "test-provider", protocol,
        "https://provider.example/v1/", secret, "test-model", 1000,"gpt_image_2");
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

  @ParameterizedTest @ValueSource(ints={301,302,307,308})
  void redirectOnGenerationCannotReplayAnAuthenticatedPost(int code) {
    status=code;
    var error=assertThrows(HttpImageProvider.ResultRetrievalException.class,
        ()->provider.generate(endpoint("openai_images","test-secret"), request));
    assertFalse(GenerationTaskConsumer.canFailOver(error));
    assertEquals(1,sent.size());
    assertTrue(fetched.isEmpty());
  }
}
