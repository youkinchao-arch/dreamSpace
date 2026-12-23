package com.dreamspace.user.weather;

import com.dreamspace.user.weather.LocationForecast.Snapshot;
import com.dreamspace.user.weather.LocationForecast.Weather;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/** Shared cache and upstream budget. A Redis outage must never turn into an upstream request storm. */
@Service
class WeatherService {
  private static final String PREFIX = "dreamspace:{weather}:v1:";
  private static final DefaultRedisScript<Long> LIMIT = new DefaultRedisScript<>("""
      if redis.call('exists', KEYS[1], KEYS[2]) > 0 then return 0 end
      local second = redis.call('incr', KEYS[3])
      if second == 1 then redis.call('expire', KEYS[3], 1) end
      if second > 4 then return 0 end
      local minute = redis.call('incr', KEYS[4])
      if minute == 1 then redis.call('expire', KEYS[4], 60) end
      if minute > 60 then return 0 end
      return 1
      """, Long.class);
  private static final DefaultRedisScript<Long> COMPLETE = new DefaultRedisScript<>("""
      if redis.call('get', KEYS[1]) ~= ARGV[1] then return 0 end
      if ARGV[2] ~= '' then redis.call('set', KEYS[2], ARGV[2], 'EX', ARGV[3]) end
      return redis.call('del', KEYS[1])
      """, Long.class);

  private final StringRedisTemplate redis;
  private final ObjectMapper mapper;
  private final LocationForecast forecast;
  private final Clock clock;
  private final ConcurrentHashMap<String, CompletableFuture<Weather>> pending = new ConcurrentHashMap<>();
  private final ThreadPoolExecutor pool = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
      new ArrayBlockingQueue<>(12), Thread.ofPlatform().daemon().name("weather-", 0).factory());

  @Autowired
  WeatherService(StringRedisTemplate redis, ObjectMapper mapper, LocationForecast forecast) {
    this(redis, mapper, forecast, Clock.systemUTC());
  }

  WeatherService(StringRedisTemplate redis, ObjectMapper mapper, LocationForecast forecast, Clock clock) {
    this.redis = redis;
    this.mapper = mapper;
    this.forecast = forecast;
    this.clock = clock;
  }

  @PreDestroy void stop() { pool.shutdownNow(); }

  CompletableFuture<Weather> current(CityIndex.City city) {
    var result = new CompletableFuture<Weather>();
    // Different city IDs can share the same rounded centre and upstream URL.
    String key = PREFIX + city.latitudeE2() + ":" + city.longitudeE2();
    var existing = pending.putIfAbsent(key, result);
    if (existing != null) return existing;
    result.orTimeout(7, TimeUnit.SECONDS).whenComplete((value, error) -> pending.remove(key, result));
    try {
      pool.execute(() -> {
        if (result.isDone()) return;
        try {
          result.complete(resolve(city, key));
        } catch (InterruptedException stopped) {
          Thread.currentThread().interrupt();
          result.complete(null);
        } catch (RuntimeException offline) {
          result.complete(null);
        }
      });
    } catch (RejectedExecutionException busy) {
      result.complete(null);
    }
    return result;
  }

  private Snapshot read(String key) {
    String data = redis.opsForValue().get(key);
    if (data == null) return null;
    try { return mapper.readValue(data, Snapshot.class); }
    catch (IOException invalid) { return null; }
  }

  private Weather resolve(CityIndex.City city, String key) throws InterruptedException {
    String lock = key + ":lock";
    String owner = UUID.randomUUID().toString();
    long now = clock.instant().getEpochSecond();
    Snapshot cached = read(key);
    if (cached != null && now < cached.expires()) return cached.current(now);
    Weather fallback = cached == null ? null : cached.current(now);
    if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lock, owner, Duration.ofSeconds(12)))) {
      // Other nodes can use the previously issued forecast while the owner revalidates.
      if (fallback != null) return fallback;
      for (int i = 0; i < 25; i++) {
        Thread.sleep(200);
        Snapshot published = read(key);
        if (published != null) return published.current(clock.instant().getEpochSecond());
        if (!Boolean.TRUE.equals(redis.hasKey(lock))) break;
      }
      return null;
    }
    String payload = "";
    long keep = 0;
    try {
      // The previous owner might have populated the cache between GET and SET NX.
      cached = read(key);
      if (cached != null && now < cached.expires()) return cached.current(now);
      Long allowed = redis.execute(LIMIT, List.of(PREFIX + "pause", key + ":pause",
          PREFIX + "second", PREFIX + "minute"));
      if (!Long.valueOf(1).equals(allowed)) return fallback;
      Snapshot fresh = forecast.load(city, cached, now);
      keep = Math.max(1, fresh.expires() - now) + Duration.ofHours(6).toSeconds();
      payload = mapper.writeValueAsString(fresh);
      return fresh.current(clock.instant().getEpochSecond());
    } catch (LocationForecast.Throttled denied) {
      redis.opsForValue().set(PREFIX + "pause", "1", Duration.ofMinutes(5));
      return fallback;
    } catch (IOException | RuntimeException unavailable) {
      redis.opsForValue().set(key + ":pause", "1", Duration.ofSeconds(60));
      return fallback;
    } finally {
      redis.execute(COMPLETE, List.of(lock, key), owner, payload, Long.toString(keep));
    }
  }
}
