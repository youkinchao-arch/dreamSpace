package com.dreamspace.host;

import com.dreamspace.shared.queue.ConsumerLease;
import com.dreamspace.shared.queue.QueueProperties;
import com.dreamspace.shared.queue.StreamPublisher;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Loaded by the host launcher only. The application continues to use the same
 * logical inbox key. Only Redis consumer names and poll leases are node-local.
 */
@Configuration(proxyBeanMethods = false)
@Profile("prod")
public class HostRuntime {
  @Bean @Primary
  public StreamPublisher hostStreams(StringRedisTemplate redis, QueueProperties properties,
      @Value("${DS_NODE_ID}") UUID node) {
    return new NodeStreams(redis, properties, node.toString(), Duration.ofSeconds(properties.leaseSeconds()));
  }

  @Bean @Primary
  public ConsumerLease hostLease(StringRedisTemplate redis, QueueProperties properties,
      @Value("${DS_NODE_ID}") UUID node) {
    return new ConsumerLease(redis, properties) {
      @Override public Lease acquire(String name) {
        var lease = super.acquire(name + "-" + node);
        if (lease.acquired()) {
          // Refresh even when all slots are busy. A long request alone does not mean the host died.
          redis.opsForValue().set(heartbeat(properties, name + "-" + node), "1",
              Duration.ofSeconds(properties.leaseSeconds()));
        }
        return lease;
      }
    };
  }

  static String heartbeat(QueueProperties p, String name) {
    return "dreamspace:worker:alive:" + p.stream() + ":" + p.consumerGroup() + ":" + name;
  }

  static final class NodeStreams extends StreamPublisher {
    private final StringRedisTemplate redis;
    private final QueueProperties properties;
    private final String node;
    private final Duration idle;
    private String foreignCursor;
    private String localCursor = "0";
    private boolean preferFresh;

    NodeStreams(StringRedisTemplate redis, QueueProperties p, String node, Duration idle) {
      super(redis, p);
      this.redis = redis;
      this.properties = p;
      this.node = node;
      this.idle = idle;
    }

    @Override public void ensureConsumerGroup() {
      try {
        redis.opsForStream().createGroup(properties.stream(), ReadOffset.from("0-0"), properties.consumerGroup());
      } catch (RuntimeException failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
          if (t.getMessage() != null && t.getMessage().startsWith("BUSYGROUP ")) return;
        }
        throw failure;
      }
    }

    @Override public List<MapRecord<String, Object, Object>> read(String name) {
      String consumer = name + "-" + node;
      return saturated(consumer) ? List.of() : super.read(consumer);
    }

    // One poller per JVM. Rotate through the local PEL so a repeatedly deferred
    // record cannot permanently starve later pending entries. Bound prefetch.
    @Override public synchronized List<MapRecord<String, Object, Object>> readPending(String name, String afterId) {
      if (!"0".equals(afterId)) return List.of();
      String consumer = name + "-" + node;
      recover(consumer);
      var page = super.readPending(consumer, localCursor);
      if (page == null || page.isEmpty()) {
        localCursor = "0";
        preferFresh = false;
        return List.of();
      }
      if (preferFresh && !saturated(consumer)) {
        preferFresh = false;
        return List.of();
      }
      // Only the first entry is guaranteed a chance at the free slot. Advance one
      // record, even for a short page, so a deferred head cannot hide its peers.
      localCursor = page.getFirst().getId().toString();
      preferFresh = true;
      return page;
    }

    private boolean saturated(String consumer) {
      int limit = batchSize() * 4;
      var entries = redis.opsForStream().pending(properties.stream(),
          Consumer.from(properties.consumerGroup(), consumer), Range.unbounded(), limit);
      return entries != null && entries.size() >= limit;
    }

    /** Advance a bounded group cursor. XCLAIM rechecks idle time atomically if peers race. */
    synchronized void recover(String consumer) {
      if (saturated(consumer)) return;
      StreamOperations<String, Object, Object> ops = redis.opsForStream();
      int window = Math.max(32, batchSize());
      Range<String> range = foreignCursor == null ? Range.unbounded()
          : Range.rightUnbounded(Range.Bound.exclusive(foreignCursor));
      var pending = ops.pending(properties.stream(), properties.consumerGroup(), range, window);
      var ids = new ArrayList<RecordId>();
      var alive = new HashMap<String, Boolean>();
      foreignCursor = null;
      if (pending == null) return;
      for (var entry : pending) {
        foreignCursor = entry.getIdAsString();
        String owner = entry.getConsumerName();
        if (consumer.equals(owner) || entry.getElapsedTimeSinceLastDelivery().compareTo(idle) < 0) continue;
        if (alive.computeIfAbsent(owner, key -> Boolean.TRUE.equals(redis.hasKey(heartbeat(properties, key))))) continue;
        ids.add(entry.getId());
        if (ids.size() >= batchSize()) break;
      }
      if (ids.size() < batchSize() && pending.size() < window) foreignCursor = null;
      if (!ids.isEmpty()) {
        ops.claim(properties.stream(), properties.consumerGroup(), consumer, idle, ids.toArray(RecordId[]::new));
      }
      // The normal pending read submits claimed events to the original consumer.
      // Only the application may acknowledge after durable completion.
    }
  }
}
