package com.dreamspace.shared.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class S3ObjectStorageTest {
  private HttpServer server;
  private AtomicReference<String> lastMethod;
  private AtomicReference<String> lastPath;
  private AtomicReference<byte[]> lastBody;
  private int port;

  @BeforeEach
  void startServer() throws IOException {
    lastMethod = new AtomicReference<>();
    lastPath = new AtomicReference<>();
    lastBody = new AtomicReference<>(new byte[0]);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", this::handle);
    server.setExecutor(Executors.newCachedThreadPool());
    server.start();
    port = server.getAddress().getPort();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  void putsGetsAndChecksObjectsUsingSignedS3Requests() throws Exception {
    S3ObjectStorage storage = new S3ObjectStorage(properties());
    byte[] payload = "image-data".getBytes(StandardCharsets.UTF_8);

    storage.put("tasks/a b/result.png", new ByteArrayInputStream(payload), payload.length, "image/png");
    assertEquals("PUT", lastMethod.get());
    assertEquals("/dreamspace/tasks/a%20b/result.png", lastPath.get());
    assertArrayEquals(payload, lastBody.get());

    assertArrayEquals(payload, storage.get("tasks/a b/result.png").readAllBytes());
    assertEquals("GET", lastMethod.get());
    assertTrue(storage.exists("tasks/a b/result.png"));
    assertEquals("HEAD", lastMethod.get());
  }

  @Test
  void existsReturnsFalseForNotFoundButGetFails() {
    S3ObjectStorage storage = new S3ObjectStorage(properties());
    assertFalse(storage.exists("missing.png"));
    assertThrows(IllegalStateException.class, () -> storage.get("missing.png"));
  }

  @Test
  void rejectsMissingS3Credentials() {
    assertThrows(IllegalStateException.class, () -> new S3ObjectStorage(
        new StorageProperties("s3", ".runtime/objects", "dreamspace", "http://127.0.0.1:" + port,
            "", "", "us-east-1", true, 1, 1)));
  }

  private StorageProperties properties() {
    return new StorageProperties("s3-compatible", ".runtime/objects", "dreamspace",
        "http://127.0.0.1:" + port, "access", "secret", "us-east-1", true, 2, 5);
  }

  private void handle(HttpExchange exchange) throws IOException {
    lastMethod.set(exchange.getRequestMethod());
    lastPath.set(exchange.getRequestURI().getRawPath());
    lastBody.set(exchange.getRequestBody().readAllBytes());
    assertTrue(exchange.getRequestHeaders().containsKey("Authorization"));
    assertTrue(exchange.getRequestHeaders().containsKey("x-amz-date"));
    assertTrue(exchange.getRequestHeaders().containsKey("x-amz-content-sha256"));
    if (exchange.getRequestURI().getPath().contains("missing")) {
      exchange.sendResponseHeaders(404, -1);
      exchange.close();
      return;
    }
    byte[] body = exchange.getRequestMethod().equals("GET") ? "image-data".getBytes(StandardCharsets.UTF_8) : new byte[0];
    exchange.sendResponseHeaders(200, exchange.getRequestMethod().equals("HEAD") ? -1 : body.length);
    try (var output = exchange.getResponseBody()) {
      output.write(body);
    }
  }
}
