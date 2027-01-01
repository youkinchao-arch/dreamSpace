package com.dreamspace.host;

import com.dreamspace.shared.queue.QueueProperties;
import com.dreamspace.shared.storage.S3ObjectStorage;
import com.dreamspace.shared.storage.StorageProperties;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Uses the exact application driver, Redis client and storage adapter. Never prints dependency URLs or secrets. */
public final class HostCheck {
  static String stage = "启动检查";
  static final class Invalid extends RuntimeException {
    Invalid(String message) { super(message); }
  }
  static void require(boolean value, String message) {
    if (!value) throw new Invalid(message);
  }
  static String env(String key) {
    String value = System.getenv(key);
    require(value != null && !value.isBlank(), "缺少配置项 " + key);
    return value;
  }

  public static void main(String[] args) {
    run(args, null);
  }

  static void run(String[] args, Database.AdminSetup setup) {
    try {
      require(args.length == 1, "需要指定检查项");
      switch (args[0]) {
        case "probe" -> {
          stage = "Redis 连接与 Streams";
          redis(false);
          stage = "对象存储";
          storage();
        }
        case "worker" -> {
          stage = "Worker 消费心跳";
          redis(true);
          videoCapability();
        }
        case "init", "upgrade", "bootstrap", "verify" -> {
          stage = "PostgreSQL 连接与账本";
          Database.run(args[0], setup);
        }
        default -> throw new Invalid("未知检查项");
      }
    } catch (Exception failure) {
      String safe = failure instanceof Invalid ? failure.getMessage()
          : failure instanceof SQLException sql ? "SQLSTATE " + sql.getSQLState()
          : failure.getClass().getSimpleName();
      System.err.println(stage + "未通过，" + safe + "。请检查 /etc/dreamspace/settings.env 与依赖服务的连接和权限。");
      System.exit(1);
    }
  }

  // Check the actual service account and PrivateTmp via its own probe, never execute configured binaries as root.
  private static void videoCapability() {
    try (var db = java.sql.DriverManager.getConnection(env("DATABASE_URL"), env("DATABASE_USERNAME"), env("DATABASE_PASSWORD"));
         var query = db.prepareStatement("""
             select ready from video_worker_capabilities
             where instance_id=? and checked_at>now()-interval '90 seconds'
             """)) {
      query.setObject(1, UUID.fromString(env("DS_NODE_ID")));
      query.setQueryTimeout(3);
      try (var rows = query.executeQuery()) {
        if (rows.next() && rows.getBoolean(1)) {
          System.out.println("本机视频工具、编解码与临时空间检查通过。");
          return;
        }
      }
    } catch (SQLException ignored) {
      // Video is optional; a missing capability cannot block an image-only host.
    }
    System.out.println("本机视频处理未就绪，图片服务可继续使用。请检查 DS_FFMPEG、DS_FFPROBE、权限及临时空间，稍后重新执行 status。");
  }

  private static void redis(boolean worker) throws Exception {
    URI url = URI.create(env("REDIS_URL"));
    var server = new RedisStandaloneConfiguration(url.getHost(), url.getPort() == -1 ? 6379 : url.getPort());
    if (url.getUserInfo() != null) {
      String[] credentials = url.getUserInfo().split(":", 2);
      if (credentials.length == 2 && !credentials[0].isEmpty()) server.setUsername(credentials[0]);
      server.setPassword(credentials[credentials.length - 1]);
    }
    if (url.getPath().length() > 1) server.setDatabase(Integer.parseInt(url.getPath().substring(1)));
    var client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(8));
    if ("rediss".equals(url.getScheme())) client.useSsl();
    var factory = new LettuceConnectionFactory(server, client.build());
    factory.afterPropertiesSet();
    try {
      var template = new StringRedisTemplate(factory);
      if (worker) {
        var p = new QueueProperties(env("QUEUE_STREAM"), env("QUEUE_GROUP"), 60, 4);
        String key = HostRuntime.heartbeat(p, "generation-worker-" + env("DS_NODE_ID"));
        for (int i = 0; i < 30; i++) {
          if (Boolean.TRUE.equals(template.hasKey(key))) {
            System.out.println("Worker 独立 Redis 消费心跳正常。");
            return;
          }
          Thread.sleep(500);
        }
        throw new Invalid("未发现本节点的心跳");
      }
      try (var connection = factory.getConnection()) {
        require("PONG".equals(connection.ping()), "Redis PING 失败");
      }
      String key = "dreamspace:install:" + UUID.randomUUID();
      var p = new QueueProperties(key, "probe", 5, 1);
      var publisher = new HostRuntime.NodeStreams(template, p, "check", Duration.ofMillis(1));
      var leaseStore = new com.dreamspace.shared.queue.ConsumerLease(template, p);
      var lease = leaseStore.acquire("probe");
      require(lease.acquired() && leaseStore.release(lease), "Redis 租约或 Lua 不可用");
      publisher.publish("probe", "probe", "{}");
      try {
        template.expire(key, Duration.ofMinutes(2));
        publisher.ensureConsumerGroup();
        publisher.ensureConsumerGroup();
        var record = publisher.read("probe").getFirst();
        Thread.sleep(10);
        publisher.recover("second-check");
        var pending = template.opsForStream().pending(key, "probe",
            org.springframework.data.domain.Range.unbounded(), 1);
        require(pending != null && pending.size() == 1 && "second-check".equals(pending.get(0).getConsumerName()),
            "Redis 跨节点接管不可用");
        publisher.ack(record.getId());
      } finally {
        template.delete(key);
      }
      System.out.println("Redis 连接、租约、Streams 和消息接管正常。");
    } finally {
      factory.destroy();
    }
  }

  private static void storage() throws Exception {
    var storage = new S3ObjectStorage(new StorageProperties("s3-compatible", "", env("OBJECT_STORAGE_BUCKET"),
        env("OBJECT_STORAGE_ENDPOINT"), env("OBJECT_STORAGE_ACCESS_KEY"), env("OBJECT_STORAGE_SECRET_KEY"),
        env("OBJECT_STORAGE_REGION"), Boolean.parseBoolean(env("OBJECT_STORAGE_PATH_STYLE")), 8, 20));
    String key = "dreamspace-install/" + UUID.randomUUID();
    byte[] content = UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII);
    stage = "对象存储 PUT";
    storage.put(key, new ByteArrayInputStream(content), content.length, "application/octet-stream");
    try {
      stage = "对象存储 HEAD/GET";
      require(storage.exists(key), "探测对象不可见");
      try (var stream = storage.get(key)) {
        require(Arrays.equals(content, stream.readNBytes(content.length + 1)), "对象回读内容不一致");
      }
    } finally {
      try { storage.delete(key); }
      catch (RuntimeException failure) {
        stage = "对象存储 DELETE，未能清理安装探测对象 " + key;
        throw failure;
      }
    }
    System.out.println("私有桶写入、检查、回读和探测对象清理正常。");
  }
}
