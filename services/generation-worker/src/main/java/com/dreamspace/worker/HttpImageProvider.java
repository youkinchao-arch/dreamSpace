package com.dreamspace.worker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class HttpImageProvider implements ImageProvider {
  private static final Logger log = LoggerFactory.getLogger(HttpImageProvider.class);
  private static final int MAX_IMAGE_REDIRECTS = 5;
  private final ObjectMapper json;
  private final HttpClient client;
  @Autowired
  public HttpImageProvider(ObjectMapper json) {
    this(json, HttpClient.newBuilder()
        // Gateways commonly return a short-lived signed CDN URL via 302/307.
        // Follow that redirect for the image fetch, while keeping the provider
        // Authorization header scoped to the authenticated generation request.
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(10)).build());
  }
  HttpImageProvider(ObjectMapper json, HttpClient client) { this.json = json; this.client = client; }
  @Override public Result generate(Endpoint e, Request r) throws Exception {
    if (e.apiKey() == null || e.apiKey().isBlank()) throw new IllegalStateException("模型节点未配置 API Key");
    String protocol = e.protocol() == null ? "" : e.protocol().trim().toLowerCase(java.util.Locale.ROOT);
    if (!protocol.equals("openai_images") && !protocol.equals("xai_images")) {
      // A configured enum is not an implemented adapter. Never silently send an
      // OpenAI-shaped payload to xAI/custom until their contracts are verified.
      throw new IllegalStateException("图片协议适配尚未完成");
    }
    if (r.referenceImage() != null && !protocol.equals("openai_images"))
      throw new IllegalStateException("当前节点不支持 GPT Image 2 参考图编辑");
    String url = e.baseUrl().replaceAll("/$", "") + (r.referenceImage() == null ? "/images/generations" : "/images/edits");
    var requestPayload = payload(protocol, e, r);
    MultipartBody multipart = r.referenceImage() == null ? null : multipart(requestPayload, r.referenceImage());
    byte[] requestBody = multipart == null ? json.writeValueAsBytes(requestPayload) : multipart.bytes();
    String boundary = multipart == null ? null : multipart.boundary();
    String requestType = r.referenceImage() == null ? "application/json" : "multipart/form-data; boundary=" + boundary;
    // Only structural parameters; never credentials, URL, prompt or image bytes.
    log.info("Image request parameters: role={}, protocol={}, ratio={}, resolution={}, count={}, size={}, quality={}, format={}, edit={}, idempotency={}",
        e.role(), protocol, r.aspectRatio(), r.resolution(), r.count(), requestPayload.get("size"), r.quality(),
        r.outputFormat(), r.referenceImage() != null, shortHash(r.idempotencyKey()));
    HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(e.timeoutMs()))
        .header("Authorization", "Bearer " + e.apiKey()).header("Content-Type", requestType);
    if (r.idempotencyKey() != null && !r.idempotencyKey().isBlank()) {
      // Gateways that support the standard header can collapse a primary and
      // backup attempt for the same logical task. Gateways that do not support
      // it simply ignore the correlation header.
      requestBuilder.header("Idempotency-Key", r.idempotencyKey());
    }
    HttpRequest req = requestBuilder.POST(HttpRequest.BodyPublishers.ofByteArray(requestBody)).build();
    HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
    if (resp.statusCode() / 100 != 2) {
      throw new ProviderException(resp.statusCode(), resp.body(), requestId(resp));
    }
    // A gateway landing page is not a generation result. Never send a second paid
    // request for a 2xx response. Leave ambiguous JSON/partial responses on the normal timer.
    String mime = resp.headers().firstValue("content-type").orElse("").split(";", 2)[0].strip();
    if ("text/html".equalsIgnoreCase(mime) && resp.body() != null) {
      String start = resp.body().stripLeading();
      if (start.regionMatches(true, 0, "<!doctype html", 0, 14)
          || start.regionMatches(true, 0, "<html", 0, 5))
        throw new ResultRetrievalException(resp.statusCode(), "invalid_html");
    }
    JsonNode root = null;
    try {
      root = json.readTree(resp.body());
      JsonNode data = root == null ? null : root.get("data");
      if (data == null && root != null && root.has("error")) {
        String requestId = firstText(root.path("error"), "request_id", "requestId", "trace_id", "traceId");
        if (requestId.isBlank()) requestId = requestId(resp);
        throw new UpstreamErrorException(resp.statusCode(), upstreamErrorDiagnostic(resp, root), requestId);
      }
      if (data == null) {
        throw new ResultRetrievalException(resp.statusCode(), resultDiagnostic(resp, root, "response_shape:data_missing"));
      }
      if (!data.isArray()) {
        throw new ResultRetrievalException(resultDiagnostic(resp, root, "response_shape:data_" + data.getNodeType().name().toLowerCase(java.util.Locale.ROOT)));
      }
      if (data.isEmpty()) {
        throw new ResultRetrievalException(resultDiagnostic(resp, root, "response_shape:data_empty"));
      }
      if (data.size() > r.count()) {
        throw new ResultRetrievalException(resultDiagnostic(resp, root, "response_shape:count_" + data.size() + "_requested_" + r.count()));
      }
      final JsonNode parsedRoot = root;
      List<Image> out = new ArrayList<>();
      List<String> itemFailures = new ArrayList<>();
      try (ExecutorService downloads = Executors.newVirtualThreadPerTaskExecutor()) {
        List<Future<DownloadOutcome>> pending = new ArrayList<>();
        for (JsonNode n : data) {
          pending.add(downloads.submit(() -> decodeItem(n, resp, parsedRoot, e.timeoutMs(), r.outputFormat())));
        }
        for (Future<DownloadOutcome> item : pending) {
          try {
            DownloadOutcome outcome = item.get();
            if (outcome.isInterrupted()) throw new InterruptedException();
            if (outcome.image() != null) out.add(outcome.image());
            else itemFailures.add(outcome.failure());
          } catch (ExecutionException failedDownload) {
            if (failedDownload.getCause() instanceof InterruptedException interrupted) throw interrupted;
            String cause = failedDownload.getCause() == null
                ? "unknown" : failedDownload.getCause().getClass().getSimpleName();
            itemFailures.add("item_failed:" + cause);
          }
        }
      }
      String requestId = requestId(resp);
      if (out.isEmpty()) {
        String stage = itemFailures.isEmpty() ? "item_empty_image" : String.join(",", itemFailures);
        throw new ResultRetrievalException(resp.statusCode(), resultDiagnostic(resp, root, stage));
      }
      String diagnostic = (out.size() < r.count() || !itemFailures.isEmpty())
          ? partialDiagnostic(out.size(), data.size(), r.count(), itemFailures) : null;
      log.info("Image provider result: role={}, status={}, request_id={}, requested={}, upstream_items={}, retrieved={}, partial={}",
          e.role(), resp.statusCode(), requestId, r.count(), data.size(), out.size(), diagnostic != null);
      return new Result(out, resp.statusCode(), requestId.isBlank() ? null : requestId, diagnostic, data.size());
    } catch (InterruptedException interrupted) {
      throw interrupted;
    } catch (UpstreamErrorException upstreamError) {
      throw upstreamError;
    } catch (Exception invalidResult) {
      String diagnostic = invalidResult instanceof ResultRetrievalException retrieval
          ? retrieval.diagnostic() : resultDiagnostic(resp, root, "decode_exception:" + invalidResult.getClass().getSimpleName());
      log.warn("Image provider result could not be decoded (status={}, diagnostic={})", resp.statusCode(), diagnostic);
      // Generation has already returned 2xx. A broken URL/body is NOT permission
      // to generate again on a backup node; also discard any private body/URL.
      throw new ResultRetrievalException(resp.statusCode(), diagnostic);
    }
  }

  private DownloadOutcome decodeItem(JsonNode n, HttpResponse<String> response, JsonNode root, int timeoutMs, String outputFormat) {
    try {
      String contentType = n.path("mime_type").isTextual() ? n.get("mime_type").asText() : mimeType(outputFormat);
      byte[] bytes;
      if (n.path("b64_json").isTextual() && !n.get("b64_json").asText().isBlank()) {
        bytes = Base64.getDecoder().decode(n.get("b64_json").asText());
      } else if (n.path("url").isTextual() && n.get("url").asText().startsWith("data:")) {
        String dataUri = n.get("url").asText();
        int comma = dataUri.indexOf(',');
        if (comma < 0 || !dataUri.substring(0, comma).contains(";base64"))
          return DownloadOutcome.failure("item_data_uri_not_base64");
        contentType = dataUri.substring(5, dataUri.indexOf(';'));
        bytes = Base64.getDecoder().decode(dataUri.substring(comma + 1));
      } else if (n.path("url").isTextual()) {
        bytes = downloadImage(URI.create(n.get("url").asText()), timeoutMs);
      } else {
        return DownloadOutcome.failure("item_missing_b64_json_and_url");
      }
      if (bytes == null || bytes.length == 0) return DownloadOutcome.failure("item_empty_image");
      var metadata = com.dreamspace.shared.images.ImagePayloadValidator.validate(bytes);
      if (!metadata.contentType().equals(contentType) || !metadata.contentType().equals(mimeType(outputFormat)))
        return DownloadOutcome.failure("item_mime_type_mismatch");
      return DownloadOutcome.success(new Image(bytes, metadata.contentType(), metadata.width(), metadata.height()));
    } catch (Exception failure) {
      if (failure instanceof InterruptedException) return DownloadOutcome.interruptedOutcome();
      if (failure instanceof ResultRetrievalException retrieval)
        return DownloadOutcome.failure(retrieval.diagnostic());
      return DownloadOutcome.failure("item_download_failed:" + failure.getClass().getSimpleName());
    }
  }

  private static String partialDiagnostic(int retrieved, int total, int requested, List<String> failures) {
    String value = "partial_result:retrieved_" + retrieved + "_of_" + total
        + ";requested_" + requested + ";failed_items=" + (failures.isEmpty() ? "none" : String.join(",", failures));
    return value.substring(0, Math.min(280, value.length()));
  }

  private static String shortHash(String value) {
    if (value == null || value.isBlank()) return "none";
    return sha256(value).substring(0, 12);
  }

  private record DownloadOutcome(Image image, String failure, boolean wasInterrupted) {
    static DownloadOutcome success(Image image) { return new DownloadOutcome(image, null, false); }
    static DownloadOutcome failure(String failure) { return new DownloadOutcome(null, failure, false); }
    static DownloadOutcome interruptedOutcome() { return new DownloadOutcome(null, null, true); }
    boolean isInterrupted() { return wasInterrupted; }
  }
  private byte[] downloadImage(URI initial, int timeoutMs) throws Exception {
    URI current = initial;
    for (int redirect = 0; redirect <= MAX_IMAGE_REDIRECTS; redirect++) {
      var response = client.send(HttpRequest.newBuilder(current)
          .timeout(Duration.ofMillis(timeoutMs)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
      int status = response.statusCode();
      if (status / 100 == 2) return response.body();
      if (status / 100 != 3 || redirect == MAX_IMAGE_REDIRECTS) {
        throw new ResultRetrievalException("image_download_http_" + status);
      }
      String location = response.headers().firstValue("Location").orElse(null);
      if (location == null || location.isBlank()) throw new ResultRetrievalException("image_download_redirect_missing_location");
      current = current.resolve(location);
    }
    throw new ResultRetrievalException("image_download_redirect_limit");
  }

  private String upstreamErrorDiagnostic(HttpResponse<String> response, JsonNode root) {
    JsonNode error = root.path("error");
    String code = firstText(error, "code", "error_code", "type");
    String message = firstText(error, "message", "detail", "status");
    String requestId = firstText(error, "request_id", "requestId", "trace_id", "traceId");
    if (requestId.isBlank()) requestId = requestId(response);
    String raw = "upstream_error_2xx"
        + (code.isBlank() ? "" : ";code=" + safeToken(code))
        + (classification(message, code).isBlank() ? "" : ";reason=" + classification(message, code))
        + (message.isBlank() ? "" : ";message_sha256=" + sha256(message))
        + (requestId.isBlank() ? "" : ";request_id=" + safeToken(requestId));
    return raw.substring(0, Math.min(240, raw.length()));
  }

  private static String classification(String message, String code) {
    String value = ((message == null ? "" : message) + " " + (code == null ? "" : code))
        .toLowerCase(java.util.Locale.ROOT);
    if (value.contains("moderation") || value.contains("content policy") || value.contains("content_policy"))
      return "content_moderation_rejected";
    if (value.contains("access forbidden") || value.contains("forbidden") || value.contains("permission"))
      return "upstream_access_forbidden";
    if (value.contains("timeout") || value.contains("timed out")) return "upstream_timeout";
    return "";
  }

  private static String firstText(JsonNode node, String... fields) {
    if (node == null || node.isMissingNode()) return "";
    for (String field : fields) {
      JsonNode value = node.path(field);
      if (value.isTextual() && !value.asText().isBlank()) return value.asText().trim();
    }
    return "";
  }

  private static String safeToken(String value) {
    return value.replaceAll("[^a-zA-Z0-9_.:/+-]", "_").substring(0, Math.min(80, value.length()));
  }

  private static String sha256(String value) {
    try {
      byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      return java.util.HexFormat.of().formatHex(digest).substring(0, 16);
    } catch (java.security.NoSuchAlgorithmException impossible) {
      return "unavailable";
    }
  }

  private static String requestId(HttpResponse<?> response) {
    for (String header : List.of("x-request-id", "request-id", "openai-request-id", "x-trace-id")) {
      String value = response.headers().firstValue(header).orElse("").trim();
      if (!value.isBlank()) return value;
    }
    return "";
  }

  private String resultDiagnostic(HttpResponse<String> response, JsonNode root, String stage) {
    String contentType = response.headers().firstValue("content-type").orElse("unknown");
    String rootFields = root == null || !root.isObject() ? "none"
        : java.util.stream.StreamSupport.stream(java.util.Spliterators.spliteratorUnknownSize(root.fieldNames(), 0), false)
            .limit(8).collect(java.util.stream.Collectors.joining(","));
    String raw = stage + ";content_type=" + contentType + ";root_fields=" + rootFields;
    return raw.replaceAll("[^a-zA-Z0-9_.,=:/+-]", "_").substring(0, Math.min(280, raw.length()));
  }

  java.util.Map<String,Object> payload(String protocol, Endpoint e, Request r) {
    var payload = new java.util.LinkedHashMap<String,Object>();
    payload.put("model", e.modelId());
    payload.put("prompt", r.prompt());
    payload.put("n", r.count());
    if (protocol.equals("xai_images")) {
      payload.put("aspect_ratio", r.aspectRatio());
      payload.put("resolution", resolution(r.resolution()));
    } else {
      com.dreamspace.shared.images.GptImage2Parameters.validateSize(r.size());
      payload.put("size", r.size());
      payload.put("quality", r.quality());
      payload.put("output_format", r.outputFormat());
      if (r.outputCompression() != null && !r.outputFormat().equals("png"))
        payload.put("output_compression", r.outputCompression());
      payload.put("background", r.background());
    }
    return payload;
  }

  private MultipartBody multipart(java.util.Map<String,Object> fields, ReferenceImage reference) throws java.io.IOException {
    if (!com.dreamspace.shared.images.GptImage2Parameters.supportedReferenceMime(reference.contentType()))
      throw new IllegalArgumentException("Unsupported GPT Image 2 reference MIME");
    String boundary = "ds-" + java.util.UUID.randomUUID().toString().replace("-", "");
    var out = new java.io.ByteArrayOutputStream();
    for (var entry : fields.entrySet()) {
      writeAscii(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n");
      // Only the MIME framing is ASCII. Keep Chinese and all other prompt characters intact.
      out.writeBytes(String.valueOf(entry.getValue()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
      writeAscii(out, "\r\n");
    }
    String extension = switch (reference.contentType()) { case "image/jpeg" -> ".jpg"; case "image/webp" -> ".webp"; default -> ".png"; };
    writeAscii(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"reference" + extension
        + "\"\r\nContent-Type: " + reference.contentType() + "\r\n\r\n");
    out.write(reference.bytes());
    writeAscii(out, "\r\n--" + boundary + "--\r\n");
    return new MultipartBody(out.toByteArray(), boundary);
  }
  private record MultipartBody(byte[] bytes, String boundary) {}
  private static void writeAscii(java.io.ByteArrayOutputStream out, String value) throws java.io.IOException {
    out.write(value.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
  }
  private static String mimeType(String format) {
    return switch (format == null ? "png" : format.toLowerCase(java.util.Locale.ROOT)) {
      case "jpeg", "jpg" -> "image/jpeg"; case "webp" -> "image/webp"; default -> "image/png";
    };
  }
  private String resolution(String value) {
    return switch (value == null ? "" : value.toUpperCase(java.util.Locale.ROOT)) {
      case "1K", "2K" -> value.toLowerCase(java.util.Locale.ROOT);
      case "4K" -> "4k";
      default -> throw new IllegalArgumentException("Unsupported image resolution");
    };
  }
  public static class ResultRetrievalException extends RuntimeException {
    private final String diagnostic;
    private final Integer httpStatus;
    public ResultRetrievalException() { this(null, "unknown"); }
    public ResultRetrievalException(String diagnostic) { this(null, diagnostic); }
    public ResultRetrievalException(int httpStatus, String diagnostic) { this(Integer.valueOf(httpStatus), diagnostic); }
    private ResultRetrievalException(Integer httpStatus, String diagnostic) {
      super("Image provider result retrieval failed");
      this.httpStatus = httpStatus;
      this.diagnostic = diagnostic == null || diagnostic.isBlank() ? "unknown" : diagnostic;
    }
    public String diagnostic() { return diagnostic; }
    public Integer httpStatus() { return httpStatus; }
  }
  public static class UpstreamErrorException extends ProviderException {
    public UpstreamErrorException(int status, String diagnostic) { this(status, diagnostic, null); }
    public UpstreamErrorException(int status, String diagnostic, String requestId) {
      super(status, diagnostic, requestId, true);
    }
  }
  public static class ProviderException extends RuntimeException {
    public final int status;
    private final String requestId;
    // Keep a bounded, redacted provider diagnostic so the attempt log can
    // distinguish an upstream rejection from an internal worker error.
    public ProviderException(int status, String body) { this(status, body, false); }
    public ProviderException(int status, String body, String requestId) {
      this(status, body, requestId, false);
    }
    protected ProviderException(int status, String body, boolean preSanitized) {
      this(status, body, null, preSanitized);
    }
    protected ProviderException(int status, String body, String requestId, boolean preSanitized) {
      super("Image provider HTTP " + status + diagnosticSuffix(body, preSanitized));
      this.status = status;
      this.requestId = requestId == null || requestId.isBlank() ? null : requestId;
    }
    public String requestId() { return requestId; }
    private static String diagnosticSuffix(String body, boolean preSanitized) {
      if (body == null || body.isBlank()) return "";
      String value = preSanitized ? body : diagnostic(body);
      return value.isBlank() ? "" : ": " + value;
    }
    private static String diagnostic(String body) {
      if (body == null || body.isBlank()) return "";
      // Keep only bounded machine-readable identifiers. Free-form provider
      // messages may echo prompts, credentials, or other private request data.
      java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
          "(?i)\\\"(?:code|type|error_code)\\\"\\s*:\\s*\\\"([a-z0-9_.:-]{1,80})\\\"")
          .matcher(body);
      java.util.LinkedHashSet<String> codes = new java.util.LinkedHashSet<>();
      while (matcher.find() && codes.size() < 3) codes.add(matcher.group(1));
      String classification = classification(body, String.join(",", codes));
      if (!classification.isBlank()) codes.add("reason=" + classification);
      return String.join(", ", codes);
    }
  }
}
