package com.dreamspace.worker;

import com.dreamspace.shared.queue.QueueProperties;
import com.dreamspace.shared.queue.StreamPublisher;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Uses a temporary Redis process and unique stream; never connects to the application Redis. */
@EnabledIfEnvironmentVariable(named = "DS_REDIS_TEST", matches = "true")
class StreamPublisherRedisRecoveryTest {
  private Process redis;
  private Path redisDir;
  private LettuceConnectionFactory factory;
  private StringRedisTemplate template;
  private String stream;
  private String consumer = "generation-worker";
  private StreamPublisher publisher;

  @BeforeEach void startIsolatedRedis() throws Exception {
    String binary = System.getenv().getOrDefault("DS_REDIS_SERVER", "redis-server");
    redisDir = Files.createTempDirectory("dreamspace-redis-recovery-");
    int port;
    try (var socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
    redis = new ProcessBuilder(binary, "--port", Integer.toString(port), "--bind", "127.0.0.1",
        "--save", "", "--appendonly", "no", "--dir", redisDir.toString())
        .redirectErrorStream(true).redirectOutput(redisDir.resolve("redis.log").toFile()).start();
    factory = new LettuceConnectionFactory("127.0.0.1", port);
    factory.afterPropertiesSet();
    template = new StringRedisTemplate(factory);
    template.afterPropertiesSet();
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    while (System.nanoTime() < deadline && redis.isAlive()) {
      try {
        if ("PONG".equals(template.getConnectionFactory().getConnection().ping())) break;
      } catch (RuntimeException notReady) {
        Thread.sleep(25);
      }
    }
    assertTrue(redis.isAlive(), "isolated redis-server should stay alive");
    assertEquals("PONG", template.getConnectionFactory().getConnection().ping());
    stream = "ds:test:generation:" + UUID.randomUUID();
    publisher = new StreamPublisher(template,
        new QueueProperties(stream, "generation-workers", 10, 2));
    publisher.ensureConsumerGroup();
  }

  @AfterEach void stopIsolatedRedis() throws Exception {
    if (template != null && stream != null) template.delete(stream);
    if (factory != null) factory.destroy();
    if (redis != null) {
      redis.destroy();
      if (!redis.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) redis.destroyForcibly();
    }
    if (redisDir != null && Files.exists(redisDir)) {
      try (var paths = Files.walk(redisDir)) {
        paths.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
          try { Files.deleteIfExists(path); } catch (IOException ignored) { }
        });
      }
    }
  }

  @Test void anotherWorkerCanRedeliverAnUnackedPendingEntry() {
    publisher.publish(UUID.randomUUID().toString(), "generation.task.queued", "{\"taskId\":\"one\"}");
    var firstDelivery = publisher.read(consumer).getFirst();

    // Separate publisher instance models another Worker process using the same
    // stable consumer identity. Redis delivery is at-least-once until ACK.
    var otherWorker = new StreamPublisher(template,
        new QueueProperties(stream, "generation-workers", 10, 2));
    var duplicateDelivery = otherWorker.readPending(consumer, "0");

    assertEquals(1, duplicateDelivery.size());
    assertEquals(firstDelivery.getId(), duplicateDelivery.getFirst().getId());
  }

  @Test void pendingMessagesRemainPaginatedAndRecoverAfterWorkerRestart() {
    publisher.publish(UUID.randomUUID().toString(), "generation.task.queued", "{\"taskId\":\"one\"}");
    publisher.publish(UUID.randomUUID().toString(), "generation.task.queued", "{\"taskId\":\"two\"}");
    publisher.publish(UUID.randomUUID().toString(), "generation.task.queued", "{\"taskId\":\"three\"}");

    var delivered = new ArrayList<>(publisher.read(consumer));
    assertEquals(2, delivered.size(), "consumer reads the configured page size");
    var nextDeliveryPage = publisher.read(consumer);
    assertEquals(1, nextDeliveryPage.size(), "the next queue read delivers the remaining message");
    delivered.addAll(nextDeliveryPage);
    List<String> recoveredIds = new ArrayList<>();
    String cursor = "0";
    while (true) {
      var page = publisher.readPending(consumer, cursor);
      if (page == null || page.isEmpty()) break;
      recoveredIds.addAll(page.stream().map(row -> row.getId().toString()).toList());
      cursor = page.getLast().getId().toString();
      if (page.size() < publisher.batchSize()) break;
    }
    assertEquals(delivered.stream().map(row -> row.getId().toString()).toList(), recoveredIds,
        "pending scan pages through every unacknowledged entry");

    publisher.ack(delivered.getFirst().getId());
    var afterAck = publisher.readPending(consumer, "0");
    assertEquals(List.of(delivered.get(1).getId().toString(), delivered.get(2).getId().toString()),
        afterAck.stream().map(row -> row.getId().toString()).toList(),
        "ACK removes only its own entry from the pending recovery set");
  }
}
