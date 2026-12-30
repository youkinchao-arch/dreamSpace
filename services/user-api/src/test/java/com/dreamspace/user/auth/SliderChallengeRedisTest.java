package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@EnabledIfEnvironmentVariable(named = "DS_REDIS_TEST", matches = "true")
class SliderChallengeRedisTest {
  private static Process server;
  private static LettuceConnectionFactory factory;
  private static StringRedisTemplate redis;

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

  private int expected(String id) {
    String key = SliderChallengeService.PREFIX + id;
    assertTrue(redis.getExpire(key) > 0 && redis.getExpire(key) <= 120);
    String value = redis.opsForValue().get(key);
    assertFalse(value.contains("@"));
    return Integer.parseInt(value.substring(value.lastIndexOf(':')+1));
  }

  @Test void onlyOneConcurrentAttemptOnTwoNodesCanConsumeTheSameChallenge() throws Exception {
    var a = new SliderChallengeService(redis);
    var b = new SliderChallengeService(redis);
    String id = a.create("login","Test@example.org","a").challengeId();
    int x = expected(id);
    try (var pool = Executors.newFixedThreadPool(8)) {
      var requests = IntStream.range(0,16).mapToObj(i -> pool.submit(() -> {
        try {
          (i % 2 == 0 ? a : b).verify("login"," test@example.org ",id,x);
          return 1;
        } catch (UserAuthService.SliderInvalidException rejected) { return 0; }
      })).toList();
      int accepted = 0;
      for (var request : requests) accepted += request.get(5,TimeUnit.SECONDS);
      assertEquals(1,accepted);
    }
    assertFalse(redis.hasKey(SliderChallengeService.PREFIX + id));
  }

  @Test void attemptsAreBoundToPurposeAndAccountAndConsumedOnErrors() {
    var service = new SliderChallengeService(redis);
    String email = "bind@example.org";
    for (String mode : new String[]{"wrong-purpose","wrong-account","miss","negative","missing","expired"}) {
      String id = service.create("verification_code",email,"b").challengeId();
      int x = expected(id);
      if (mode.equals("expired")) redis.expire(SliderChallengeService.PREFIX + id, Duration.ZERO);
      Integer position = switch(mode) { case "missing" -> null; case "negative" -> -1; case "miss" -> x+5; default -> x; };
      assertThrows(UserAuthService.SliderInvalidException.class, () -> service.verify(
          mode.equals("wrong-purpose") ? "login" : "verification_code",
          mode.equals("wrong-account") ? "other@example.org" : email, id, position),mode);
      assertThrows(UserAuthService.SliderInvalidException.class, () -> service.verify("verification_code",email,id,x));
    }
    String id = service.create("verification_code",email,"b").challengeId();
    service.verify("verification_code",email,id,expected(id)+4);
  }

  @Test void rateLimitIsSharedAndScoped() {
    var service = new SliderChallengeService(redis);
    for (int i=0; i<12; i++) service.create("login","limit@example.org","c");
    var error = assertThrows(UserAuthService.SliderRateLimitException.class,
        () -> new SliderChallengeService(redis).create("login","LIMIT@example.org","d"));
    assertTrue(error.retryAfterSeconds() >= 1 && error.retryAfterSeconds() <= 60);
    service.create("verification_code","limit@example.org","c");
    service.create("login","next@example.org","c");
  }

  @Test void wechatBindingProofCannotBeExchangedWithRegistrationOrLogin() {
    var service = new SliderChallengeService(redis);
    String email = "wechat@example.org";
    for (String from : new String[]{"login","verification_code","wechat_binding","email_link"}) {
      for (String to : new String[]{"login","verification_code","wechat_binding","email_link"}) {
        String id = service.create(from,email,"wechat-peer").challengeId();
        int x = expected(id);
        if (from.equals(to)) service.verify(to," WECHAT@example.org ",id,x);
        else assertThrows(UserAuthService.SliderInvalidException.class,()->service.verify(to,email,id,x));
        assertThrows(UserAuthService.SliderInvalidException.class,()->service.verify(from,email,id,x));
      }
    }
  }
}
