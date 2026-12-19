package com.dreamspace.admin.operations;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Optional, durable delivery of operations alerts to one operator webhook.
 * An empty URL disables both enqueueing and network I/O. This service never
 * changes generation, storage, credit, or ledger state.
 */
@Service
public class OperationsAlertNotificationService {
  private final JdbcTemplate jdbc;
  private final String webhookUrl;
  private final String webhookSecret;
  private final int batchSize;
  private final int maxAttempts;
  private final long requestTimeoutMs;
  private final long leaseSeconds;
  private final long retryBaseSeconds;
  private final HttpClient httpClient;

  public OperationsAlertNotificationService(
      JdbcTemplate jdbc,
      @Value("${dream-space.operations.notifications.webhook-url:}") String webhookUrl,
      @Value("${dream-space.operations.notifications.webhook-secret:}") String webhookSecret,
      @Value("${dream-space.operations.notifications.batch-size:10}") int batchSize,
      @Value("${dream-space.operations.notifications.max-attempts:8}") int maxAttempts,
      @Value("${dream-space.operations.notifications.request-timeout-ms:5000}") long requestTimeoutMs,
      @Value("${dream-space.operations.notifications.lease-seconds:60}") long leaseSeconds,
      @Value("${dream-space.operations.notifications.retry-base-seconds:10}") long retryBaseSeconds) {
    this.jdbc = jdbc;
    this.webhookUrl = trim(webhookUrl);
    this.webhookSecret = webhookSecret == null ? "" : webhookSecret;
    this.batchSize = clamp(batchSize, 1, 100);
    this.maxAttempts = clamp(maxAttempts, 1, 20);
    this.requestTimeoutMs = clamp(requestTimeoutMs, 250, 60_000);
    this.leaseSeconds = clamp(leaseSeconds, 5, 900);
    this.retryBaseSeconds = clamp(retryBaseSeconds, 1, 3600);
    this.httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(this.requestTimeoutMs))
        .build();
  }

  public boolean enabled() {
    return !webhookUrl.isBlank();
  }

  /**
   * Enqueue one notification for the current alert episode. The alert's
   * notification_epoch only changes when a resolved alert reopens, so repeated
   * runtime refreshes cannot flood the queue.
   */
  public void enqueue(String dedupeKey) {
    if (!enabled() || dedupeKey == null || dedupeKey.isBlank()) return;
    jdbc.update("""
        insert into operations_alert_deliveries(alert_id,dedupe_key,channel,payload,status,attempts,next_attempt_at,created_at,updated_at)
        select id,
               dedupe_key || ':' || notification_epoch,
               'webhook',
               jsonb_build_object(
                 'event','operations.alert',
                 'occurred_at',now(),
                 'alert',jsonb_build_object(
                   'dedupe_key',dedupe_key,
                   'code',code,
                   'severity',severity,
                   'title',title,
                   'detail',detail,
                   'status',status,
                   'occurrence_count',occurrence_count,
                   'first_seen_at',first_seen_at,
                   'last_seen_at',last_seen_at,
                   'metadata',metadata)),
               'pending',0,now(),now(),now()
        from operations_alerts
        where dedupe_key=? and status in ('open','acknowledged')
        on conflict (dedupe_key) do nothing
        """, dedupeKey);
  }

  /**
   * Claim and deliver a small batch. Database and network failures are
   * isolated per delivery and never escape the scheduler thread.
   */
  @Scheduled(
      fixedDelayString = "${dream-space.operations.notifications.dispatch-ms:5000}",
      initialDelayString = "${dream-space.operations.notifications.initial-delay-ms:15000}")
  public void dispatchPending() {
    if (!enabled()) return;
    try {
      jdbc.update("""
          update operations_alert_deliveries
          set status='pending', locked_at=null, updated_at=now()
          where status='sending' and locked_at < now() - (? * interval '1 second')
          """, leaseSeconds);
      List<Map<String, Object>> rows = jdbc.queryForList("""
          update operations_alert_deliveries d
          set status='sending', locked_at=now(), attempts=d.attempts+1, updated_at=now()
          where d.id in (
            select id from operations_alert_deliveries
            where status='pending' and next_attempt_at <= now()
            order by created_at
            limit ?
            for update skip locked)
          returning id::text as id, payload::text as payload, attempts
          """, batchSize);
      for (Map<String, Object> row : rows) deliver(row);
    } catch (DataAccessException ignored) {
      // The next scheduled run will reclaim stale sending rows and retry.
    } catch (RuntimeException ignored) {
      // A malformed row must not stop future notification attempts.
    }
  }

  private void deliver(Map<String, Object> row) {
    UUID id;
    try {
      id = UUID.fromString(String.valueOf(row.get("id")));
    } catch (RuntimeException invalidId) {
      return;
    }
    String payload = String.valueOf(row.getOrDefault("payload", "{}"));
    int attempt = number(row.get("attempts"));
    try {
      HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(webhookUrl))
          .timeout(Duration.ofMillis(requestTimeoutMs))
          .header("Content-Type", "application/json")
          .header("X-Dream-Space-Event", "operations.alert")
          .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
      if (!webhookSecret.isBlank()) {
        request.header("X-Dream-Space-Signature", "sha256=" + sign(payload, webhookSecret));
      }
      HttpResponse<Void> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.discarding());
      int status = response.statusCode();
      if (status >= 200 && status < 300) {
        jdbc.update("""
            update operations_alert_deliveries
            set status='delivered',delivered_at=now(),locked_at=null,last_error=null,updated_at=now()
            where id=? and status='sending'
            """, id);
      } else {
        fail(id, attempt, "webhook HTTP " + status);
      }
    } catch (Exception failure) {
      fail(id, attempt, safeError(failure));
    }
  }

  private void fail(UUID id, int attempt, String error) {
    if (attempt >= maxAttempts) {
      jdbc.update("""
          update operations_alert_deliveries
          set status='failed',locked_at=null,last_error=?,updated_at=now()
          where id=? and status='sending'
          """, truncate(error), id);
      return;
    }
    long delay = backoffSeconds(attempt, retryBaseSeconds);
    jdbc.update("""
        update operations_alert_deliveries
        set status='pending',locked_at=null,last_error=?,next_attempt_at=now() + (? * interval '1 second'),updated_at=now()
        where id=? and status='sending'
        """, truncate(error), delay, id);
  }

  static long backoffSeconds(int attempt, long baseSeconds) {
    int exponent = Math.max(0, Math.min(attempt - 1, 16));
    long multiplier = 1L << exponent;
    return Math.min(3600L, Math.max(1L, baseSeconds) * multiplier);
  }

  static String sign(String payload, String secret) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception failure) {
      throw new IllegalStateException("无法生成告警签名", failure);
    }
  }

  private static int number(Object value) {
    if (value instanceof Number n) return n.intValue();
    try {
      return Integer.parseInt(String.valueOf(value));
    } catch (RuntimeException ignored) {
      return 0;
    }
  }

  private static String safeError(Exception failure) {
    String message = failure.getMessage();
    return failure.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
  }

  private static String truncate(String value) {
    if (value == null) return "unknown";
    return value.length() <= 900 ? value : value.substring(0, 900);
  }

  private static int clamp(int value, int min, int max) {
    return Math.max(min, Math.min(max, value));
  }

  private static long clamp(long value, long min, long max) {
    return Math.max(min, Math.min(max, value));
  }

  private static String trim(String value) {
    return value == null ? "" : value.trim();
  }
}
