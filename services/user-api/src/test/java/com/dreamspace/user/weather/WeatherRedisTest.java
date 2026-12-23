package com.dreamspace.user.weather;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.dreamspace.user.weather.LocationForecast.Hour;
import com.dreamspace.user.weather.LocationForecast.Snapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@EnabledIfEnvironmentVariable(named = "DS_REDIS_TEST", matches = "true")
class WeatherRedisTest {
  private static Process server;
  private static LettuceConnectionFactory factory;
  private static StringRedisTemplate redis;
  private final ObjectMapper mapper = new ObjectMapper();
  private final LocationForecast upstream = mock(LocationForecast.class);
  private final Clock clock = mock(Clock.class);
  private final long now = Instant.parse("2026-01-01T03:00:00Z").getEpochSecond();
  private WeatherService a, b;
  private final CityIndex.City city = CityIndex.find(1795565);
  private final Snapshot report = new Snapshot(now - 300, now + 600, "source-date",
      List.of(new Hour(now, 21, "cloudy")));

  @BeforeAll static void temporaryServer(@TempDir Path dir) throws Exception {
    int port;
    try (var socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
    server = new ProcessBuilder(System.getenv().getOrDefault("DS_REDIS_SERVER", "redis-server"),
        "--port", Integer.toString(port), "--bind", "127.0.0.1", "--save", "", "--appendonly", "no",
        "--dir", dir.toString()).redirectErrorStream(true).redirectOutput(dir.resolve("redis.log").toFile()).start();
    factory = new LettuceConnectionFactory("127.0.0.1", port);
    factory.afterPropertiesSet();
    redis = new StringRedisTemplate(factory);
    for (int i = 0; i < 100 && server.isAlive(); i++) {
      try (var connection = factory.getConnection()) {
        if ("PONG".equals(connection.ping())) return;
      } catch (RuntimeException starting) { Thread.sleep(50); }
    }
    fail("Temporary Redis did not start");
  }

  @AfterAll static void closeServer() throws InterruptedException {
    if (factory != null) factory.destroy();
    if (server != null) {
      server.destroy();
      if (!server.waitFor(2, TimeUnit.SECONDS)) server.destroyForcibly();
    }
  }

  @BeforeEach void nodes() {
    when(clock.instant()).thenReturn(Instant.ofEpochSecond(now));
    a = new WeatherService(redis, mapper, upstream, clock);
    b = new WeatherService(redis, mapper, upstream, clock);
  }

  @AfterEach void close() {
    a.stop();
    b.stop();
    redis.delete(redis.keys("dreamspace:{weather}:*"));
  }

  @Test void coalescesRequestsAcrossTwoNodesAndUsesTheSharedCache() throws Exception {
    var started = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    when(upstream.load(city, null, now)).thenAnswer(invocation -> {
      started.countDown();
      release.await(3, TimeUnit.SECONDS);
      return report;
    });
    var first = a.current(city);
    assertTrue(started.await(3, TimeUnit.SECONDS));
    assertSame(first, a.current(city));
    var second = b.current(city);
    release.countDown();
    assertEquals(report.current(now), first.get(3, TimeUnit.SECONDS));
    assertEquals(first.join(), second.get(3, TimeUnit.SECONDS));
    assertEquals(first.join(), b.current(city).join());
    verify(upstream, times(1)).load(any(), any(), anyLong());
  }

  @Test void differentCityIdsWithTheSameRoundedCentreReuseOneUpstreamResponse() throws Exception {
    when(upstream.load(city, null, now)).thenReturn(report);
    var district = new CityIndex.City(123, city.latitudeE2(), city.longitudeE2());
    assertEquals(report.current(now), a.current(city).join());
    assertEquals(report.current(now), b.current(district).join());
    verify(upstream, times(1)).load(any(), any(), anyLong());
  }

  @Test void keepsTheCorrectHourOnFailureAndBacksOffAcrossNodes() throws Exception {
    when(upstream.load(city, null, now)).thenReturn(report);
    assertFalse(a.current(city).join().stale());
    when(clock.instant()).thenReturn(Instant.ofEpochSecond(now + 601));
    when(upstream.load(city, report, now + 601)).thenThrow(new IOException());
    assertTrue(b.current(city).join().stale());
    assertEquals(21, a.current(city).join().temperature());
    when(clock.instant()).thenReturn(Instant.ofEpochSecond(now + 3600));
    assertNull(a.current(city).join());
    verify(upstream, times(2)).load(any(), any(), anyLong());
  }

  @Test void throttlingStopsNewUpstreamRequestsButDoesNotHideCachedCities() throws Exception {
    when(upstream.load(city, null, now)).thenReturn(report);
    var cached = a.current(city).join();
    when(upstream.load(CityIndex.find(1816670), null, now)).thenThrow(new LocationForecast.Throttled());
    assertNull(b.current(CityIndex.find(1816670)).join());
    assertNull(a.current(CityIndex.find(1796236)).join());
    assertEquals(cached, b.current(city).join());
    verify(upstream, times(2)).load(any(), any(), anyLong());
  }

  @Test void sharedLimitAndUnavailableRedisBothPreventOutboundCalls() throws Exception {
    redis.opsForValue().set("dreamspace:{weather}:v1:minute", "60");
    assertNull(a.current(city).join());
    assertNull(b.current(CityIndex.find(1816670)).join());
    var broken = mock(StringRedisTemplate.class);
    when(broken.opsForValue()).thenThrow(new IllegalStateException("offline"));
    var offline = new WeatherService(broken, mapper, upstream, clock);
    try { assertNull(offline.current(city).join()); } finally { offline.stop(); }
    verifyNoInteractions(upstream);
  }
}
