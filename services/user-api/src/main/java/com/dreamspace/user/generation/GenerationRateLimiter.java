package com.dreamspace.user.generation;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Admission limiter for task creation. It is deliberately checked after the
 * idempotency lookup and credit validation so retries do not consume a slot
 * and rejected requests do not reserve points.
 */
@Component
public class GenerationRateLimiter {
  private static final Logger log = LoggerFactory.getLogger(GenerationRateLimiter.class);
  private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>("""
      local user_count = redis.call('incr', KEYS[1])
      if user_count == 1 then redis.call('expire', KEYS[1], ARGV[3]) end
      local platform_count = redis.call('incr', KEYS[2])
      if platform_count == 1 then redis.call('expire', KEYS[2], ARGV[3]) end
      if user_count > tonumber(ARGV[1]) or platform_count > tonumber(ARGV[2]) then
        redis.call('decr', KEYS[1])
        redis.call('decr', KEYS[2])
        return 0
      end
      return 1
      """, Long.class);

  private final StringRedisTemplate redis;
  private final int perUser;
  private final int platform;
  private final int windowSeconds;

  public GenerationRateLimiter(
      StringRedisTemplate redis,
      @Value("${dream-space.rate-limit.generation-per-user:60}") int perUser,
      @Value("${dream-space.rate-limit.generation-platform:300}") int platform,
      @Value("${dream-space.rate-limit.window-seconds:60}") int windowSeconds) {
    this.redis = redis;
    this.perUser = Math.max(0, perUser);
    this.platform = Math.max(0, platform);
    this.windowSeconds = Math.max(1, windowSeconds);
  }

  /** Returns true when the task may enter the existing transaction. */
  public boolean tryAcquire(UUID userId) {
    if (perUser == 0 || platform == 0) return true;
    try {
      Long result = redis.execute(
          SCRIPT,
          List.of("dreamspace:rate:generation:user:" + userId,
              "dreamspace:rate:generation:platform"),
          Integer.toString(perUser), Integer.toString(platform), Integer.toString(windowSeconds));
      if (result == null) {
        log.warn("Generation rate limiter returned no result; allowing request");
        return true;
      }
      return result == 1L;
    } catch (RuntimeException unavailable) {
      // Rate limiting must not turn a temporary Redis outage into lost tasks;
      // the existing database/queue path remains authoritative.
      log.warn("Generation rate limiter unavailable; allowing request", unavailable);
      return true;
    }
  }

  public Duration retryAfter() {
    return Duration.ofSeconds(windowSeconds);
  }

  int perUserLimit() { return perUser; }
  int platformLimit() { return platform; }
  int windowSeconds() { return windowSeconds; }
}
