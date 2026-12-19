package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.Invocation;
import org.springframework.jdbc.core.JdbcTemplate;

class OperationsAlertNotificationServiceTest {
  private HttpServer server;

  @AfterEach
  void stopServer() {
    if (server != null) server.stop(0);
  }

  @Test
  void emptyUrlDisablesQueueAndNetworkWithoutJdbcCalls() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OperationsAlertNotificationService service = service(jdbc, "", "");

    assertFalse(service.enabled());
    service.enqueue("endpoint.model.primary");
    service.dispatchPending();

    verifyNoInteractions(jdbc);
  }

  @Test
  void signatureAndBackoffAreDeterministicAndBounded() {
    String payload = "{\"event\":\"operations.alert\"}";
    String signature = OperationsAlertNotificationService.sign(payload, "test-secret");

    assertTrue(signature.matches("[0-9a-f]{64}"));
    assertNotEquals(signature, OperationsAlertNotificationService.sign(payload, "other-secret"));
    assertTrue(OperationsAlertNotificationService.backoffSeconds(1, 10) == 10);
    assertTrue(OperationsAlertNotificationService.backoffSeconds(4, 10) == 80);
    assertTrue(OperationsAlertNotificationService.backoffSeconds(99, 10) <= 3600);
  }

  @Test
  void enqueueUsesAlertEpisodeDedupeKeyAndNeverTouchesGenerationTables() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    OperationsAlertNotificationService service = service(jdbc, "http://127.0.0.1:1/alerts", "");

    service.enqueue("generation.result_consistency");

    verify(jdbc).update(anyString(), any(Object[].class));
    Invocation invocation = org.mockito.Mockito.mockingDetails(jdbc).getInvocations().stream()
        .filter(item -> item.getMethod().getName().equals("update"))
        .findFirst()
        .orElseThrow();
    String sql = String.valueOf(invocation.getArguments()[0]).toLowerCase();
    assertTrue(sql.contains("operations_alert_deliveries"));
    assertTrue(sql.contains("notification_epoch"));
    assertFalse(sql.contains("generation_tasks"));
    assertFalse(sql.contains("credit_transactions"));
  }

  @Test
  void successfulDeliveryMarksRowDeliveredAndSendsSignature() throws Exception {
    AtomicReference<String> receivedPayload = new AtomicReference<>();
    AtomicReference<String> receivedSignature = new AtomicReference<>();
    startServer(exchange -> {
      receivedPayload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      receivedSignature.set(exchange.getRequestHeaders().getFirst("X-Dream-Space-Signature"));
      exchange.sendResponseHeaders(204, -1);
      exchange.close();
    });

    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID deliveryId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(
        Map.of("id", deliveryId.toString(), "payload", "{\"ok\":true}", "attempts", 1)));
    OperationsAlertNotificationService service = service(jdbc, endpoint(), "test-secret");

    service.dispatchPending();

    assertTrue(receivedPayload.get().contains("\"ok\":true"));
    assertTrue(receivedSignature.get().startsWith("sha256="));
    assertTrue(org.mockito.Mockito.mockingDetails(jdbc).getInvocations().stream()
        .filter(item -> item.getMethod().getName().equals("update"))
        .map(item -> String.valueOf(item.getArguments()[0]).toLowerCase())
        .anyMatch(sql -> sql.contains("status='delivered'")));
  }

  @Test
  void failedDeliveryIsRetriedWithErrorAndDoesNotEscapeScheduler() throws Exception {
    startServer(exchange -> {
      exchange.sendResponseHeaders(500, 0);
      exchange.getResponseBody().write("upstream unavailable".getBytes(StandardCharsets.UTF_8));
      exchange.close();
    });

    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID deliveryId = UUID.randomUUID();
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(
        Map.of("id", deliveryId.toString(), "payload", "{}", "attempts", 1)));
    OperationsAlertNotificationService service = new OperationsAlertNotificationService(
        jdbc, endpoint(), "", 5, 3, 2000, 5, 1);

    service.dispatchPending();

    assertTrue(org.mockito.Mockito.mockingDetails(jdbc).getInvocations().stream()
        .filter(item -> item.getMethod().getName().equals("update"))
        .map(item -> String.valueOf(item.getArguments()[0]).toLowerCase())
        .anyMatch(sql -> sql.contains("status='pending'") && sql.contains("next_attempt_at")));
  }

  private OperationsAlertNotificationService service(JdbcTemplate jdbc, String url, String secret) {
    return new OperationsAlertNotificationService(jdbc, url, secret, 5, 3, 2000, 5, 1);
  }

  private void startServer(com.sun.net.httpserver.HttpHandler handler) throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/alerts", handler);
    server.start();
  }

  private String endpoint() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/alerts";
  }
}
