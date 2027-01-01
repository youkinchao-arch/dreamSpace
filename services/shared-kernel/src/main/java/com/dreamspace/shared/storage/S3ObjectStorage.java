package com.dreamspace.shared.storage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Minimal AWS Signature V4 S3-compatible object storage adapter. */
public final class S3ObjectStorage implements ObjectStorage {
  private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
      .withZone(ZoneOffset.UTC);
  private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")
      .withZone(ZoneOffset.UTC);
  private final StorageProperties properties;
  private final HttpClient client;
  private final URI endpoint;

  public S3ObjectStorage(StorageProperties properties) {
    if (!"s3".equalsIgnoreCase(properties.backend()) && !"s3-compatible".equalsIgnoreCase(properties.backend())) {
      throw new IllegalStateException("Unsupported object storage backend: " + properties.backend());
    }
    if (properties.bucket().isBlank()) throw new IllegalStateException("S3 bucket is required");
    if (properties.accessKey().isBlank() || properties.secretKey().isBlank())
      throw new IllegalStateException("S3 access key and secret key are required");
    this.properties = properties;
    this.endpoint = parseEndpoint(properties);
    this.client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(properties.connectTimeoutSeconds()))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
  }

  @Override
  public void put(String key, InputStream data, long length, String contentType) {
    byte[] bytes = readAll(data);
    if (length >= 0 && length != bytes.length)
      throw new IllegalArgumentException("Object length does not match payload");
    String type = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
    send("PUT", key, bytes, type, false);
  }

  @Override
  public InputStream get(String key) {
    HttpResponse<byte[]> response = send("GET", key, new byte[0], null, true);
    return new ByteArrayInputStream(response.body());
  }

  @Override
  public boolean exists(String key) {
    HttpResponse<byte[]> response = send("HEAD", key, new byte[0], null, false, true);
    return response.statusCode() >= 200 && response.statusCode() < 300;
  }

  @Override
  public void delete(String key) { send("DELETE", key, new byte[0], null, false); }

  private HttpResponse<byte[]> send(String method, String key, byte[] payload, String contentType, boolean readBody) {
    return send(method, key, payload, contentType, readBody, false);
  }

  private HttpResponse<byte[]> send(String method, String key, byte[] payload, String contentType,
      boolean readBody, boolean allowNotFound) {
    var request=signed(method,key,sha256(payload),contentType);
    HttpRequest.BodyPublisher body = method.equals("GET") || method.equals("HEAD")
        ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(payload);
    request.method(method, body);
    try {
      HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
      if ((response.statusCode() < 200 || response.statusCode() >= 300)
          && !(allowNotFound && response.statusCode() == 404)) {
        throw new IllegalStateException("S3 " + method + " failed with HTTP " + response.statusCode()
            + (readBody && response.body().length > 0 ? ": " + new String(response.body(), StandardCharsets.UTF_8) : ""));
      }
      return response;
    } catch (IOException | InterruptedException e) {
      if (e instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new IllegalStateException("S3 " + method + " request failed", e);
    }
  }

  @Override public void putFile(String key,java.nio.file.Path file,String contentType,String sha256) throws IOException {
    var request=signed("PUT",key,sha256,contentType).PUT(HttpRequest.BodyPublishers.ofFile(file)).build();
    try {
      var response=client.send(request,HttpResponse.BodyHandlers.discarding());
      if (response.statusCode()/100!=2) throw new IOException("Private storage PUT failed");
    } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Upload interrupted"); }
  }

  @Override public InputStream open(String key,long start,long length,long total) throws IOException {
    boolean range=start!=0 || length!=total;
    var builder=signed("GET",key,sha256(new byte[0]),null).GET();
    String span=start+"-"+(start+length-1);
    if (range) builder.header("Range","bytes="+span);
    try {
      var response=client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
      var stream=response.body();
      if (response.statusCode()!=(range?206:200)
          || response.headers().firstValueAsLong("Content-Length").orElse(-1)!=length
          || range && !("bytes "+span+"/"+total).equals(response.headers().firstValue("Content-Range").orElse(""))) {
        stream.close();
        throw new IOException("Private storage returned unexpected range");
      }
      java.util.concurrent.CompletableFuture.delayedExecutor(properties.readTimeoutSeconds(),java.util.concurrent.TimeUnit.SECONDS)
          .execute(()-> { try {stream.close();} catch(IOException ignored) {} });
      return stream;
    } catch (InterruptedException e) {Thread.currentThread().interrupt(); throw new IOException("Read interrupted");}
  }

  private HttpRequest.Builder signed(String method,String key,String payloadHash,String contentType) {
    String normalizedKey = validateKey(key);
    Instant now = Instant.now();
    String amzDate = AMZ_DATE.format(now);
    String date = SHORT_DATE.format(now);
    URI uri = objectUri(normalizedKey);
    String host = uri.getRawAuthority();
    String canonicalUri = uri.getRawPath();
    String canonicalHeaders = "host:" + host + "\n" + "x-amz-content-sha256:" + payloadHash + "\n" + "x-amz-date:" + amzDate + "\n";
    String signedHeaders = "host;x-amz-content-sha256;x-amz-date";
    if (contentType != null) {
      canonicalHeaders = "content-type:" + normalizeHeader(contentType) + "\n" + canonicalHeaders;
      signedHeaders = "content-type;" + signedHeaders;
    }
    String canonicalRequest = method + "\n" + canonicalUri + "\n\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + payloadHash;
    String scope = date + "/" + properties.region() + "/s3/aws4_request";
    String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n" + sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8));
    String signature = HexFormat.of().formatHex(hmac(signingKey(date), stringToSign));
    String authorization = "AWS4-HMAC-SHA256 Credential=" + properties.accessKey() + "/" + scope
        + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;

    HttpRequest.Builder request = HttpRequest.newBuilder(uri)
        .timeout(Duration.ofSeconds(properties.readTimeoutSeconds()))
        .header("x-amz-date", amzDate)
        .header("x-amz-content-sha256", payloadHash)
        .header("Authorization", authorization);
    if (contentType != null) request.header("Content-Type", contentType);
    return request;
  }

  private URI objectUri(String key) {
    String base = endpoint.toString().replaceAll("/$", "");
    String path = "/" + percentEncode(properties.bucket()) + "/" + encodePath(key);
    if (!properties.pathStyle()) {
      try {
        URI virtual = new URI(endpoint.getScheme(), properties.bucket() + "." + endpoint.getRawAuthority(),
            endpoint.getRawPath() + "/" + encodePath(key), null, null);
        return virtual;
      } catch (URISyntaxException e) {
        throw new IllegalStateException("Invalid S3 endpoint", e);
      }
    }
    return URI.create(base + path);
  }

  private static URI parseEndpoint(StorageProperties properties) {
    String configured = properties.endpoint().trim();
    if (configured.isBlank()) configured = "https://s3." + properties.region() + ".amazonaws.com";
    try {
      URI uri = URI.create(configured);
      if (uri.getScheme() == null || uri.getRawAuthority() == null)
        throw new IllegalArgumentException("S3 endpoint must include scheme and host");
      return uri;
    } catch (RuntimeException e) {
      throw new IllegalStateException("Invalid S3 endpoint", e);
    }
  }

  private byte[] signingKey(String date) {
    byte[] kDate = hmac(("AWS4" + properties.secretKey()).getBytes(StandardCharsets.UTF_8), date);
    byte[] kRegion = hmac(kDate, properties.region());
    byte[] kService = hmac(kRegion, "s3");
    return hmac(kService, "aws4_request");
  }

  private static byte[] readAll(InputStream input) {
    try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      in.transferTo(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new IllegalStateException("Object read failed", e);
    }
  }

  private static String validateKey(String key) {
    if (key == null || key.isBlank() || key.contains("\\") || key.startsWith("/") || key.contains(".."))
      throw new IllegalArgumentException("Invalid object key");
    return key;
  }

  private static String encodePath(String key) {
    StringBuilder result = new StringBuilder();
    for (String part : key.split("/", -1)) {
      if (result.length() > 0) result.append('/');
      result.append(percentEncode(part));
    }
    return result.toString();
  }

  private static String percentEncode(String value) {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    StringBuilder result = new StringBuilder();
    for (byte b : bytes) {
      int c = b & 0xff;
      if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~')
        result.append((char) c);
      else result.append('%').append(String.format("%02X", c));
    }
    return result.toString();
  }

  private static String normalizeHeader(String value) { return value.trim().replaceAll("\\s+", " "); }
  private static String sha256(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch (Exception e) { throw new IllegalStateException(e); } }
  private static byte[] hmac(byte[] key, String value) { return hmac(key, value.getBytes(StandardCharsets.UTF_8)); }
  private static byte[] hmac(byte[] key, byte[] value) {
    try { Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(key, "HmacSHA256")); return mac.doFinal(value); }
    catch (Exception e) { throw new IllegalStateException("S3 signing failed", e); }
  }
}
