package com.dreamspace.shared.queue;

import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import java.util.List;

@Component
public class ConsumerLease {
  private final StringRedisTemplate redis;
  private final QueueProperties properties;

  public ConsumerLease(StringRedisTemplate redis, QueueProperties properties) {
    this.redis = redis;
    this.properties = properties;
  }

  public Lease acquire(String consumerName) {
    String token = UUID.randomUUID().toString();
    String key = "dreamspace:lease:" + properties.stream() + ":" + consumerName;
    Boolean acquired = redis.opsForValue().setIfAbsent(key, token, Duration.ofSeconds(properties.leaseSeconds()));
    return new Lease(key, token, Boolean.TRUE.equals(acquired));
  }

  public record Lease(String key, String token, boolean acquired) {}

  public boolean release(Lease lease) {
    if (!lease.acquired()) return false;
    DefaultRedisScript<Long> script = new DefaultRedisScript<>(
        "if redis.call('get',KEYS[1]) == ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end", Long.class);
    return redis.execute(script, List.of(lease.key()), lease.token()) == 1L;
  }
}
