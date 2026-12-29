package com.dreamspace.user.auth;

import static com.dreamspace.user.auth.WechatLoginConfig.*;
import com.dreamspace.user.auth.WechatOAuthClient.Channel;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Short-lived proof of a browser-initiated WeChat login, shared between user API nodes. */
@Component
class WechatFlows {
  static final String PREFIX = "dreamspace:user:wechat:";
  static final Duration AUTHORIZE = Duration.ofMinutes(5);
  static final Duration FINISH = Duration.ofMinutes(10);
  // Hold one key throughout the flow. A cancellation or expiry during a slow exchange
  // removes that key and prevents a later response from resurrecting the authorization.
  private static final DefaultRedisScript<String> CLAIM = new DefaultRedisScript<>("""
      local value = redis.call('GET', KEYS[1])
      if not value or string.sub(value, 1, #ARGV[1]) ~= ARGV[1] then return nil end
      local ttl = redis.call('PTTL', KEYS[1])
      if ttl <= 0 then return nil end
      redis.call('PSETEX', KEYS[1], ttl, ARGV[2])
      return string.sub(value, #ARGV[1]+1)
      """, String.class);
  private static final DefaultRedisScript<Long> ADVANCE = new DefaultRedisScript<>("""
      if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
      if ARGV[2] == '' then return redis.call('DEL', KEYS[1]) end
      local ttl = tonumber(ARGV[3])
      if ttl == 0 then ttl = redis.call('PTTL', KEYS[1]) end
      if ttl <= 0 then return 0 end
      redis.call('PSETEX', KEYS[1], ttl, ARGV[2])
      return ttl
      """, Long.class);
  private static final DefaultRedisScript<Long> LIMIT = new DefaultRedisScript<>("""
      local total = redis.call('INCR', KEYS[1])
      if total == 1 then redis.call('EXPIRE', KEYS[1], 60) end
      return total
      """, Long.class);

  private final StringRedisTemplate redis;
  private final ObjectMapper json;
  private final WechatLoginConfig config;
  private final WechatOAuthClient client;

  WechatFlows(StringRedisTemplate redis, ObjectMapper json, WechatLoginConfig config, WechatOAuthClient client) {
    this.redis = redis;
    this.json = json;
    this.config = config;
    this.client = client;
  }

  record Start(String attempt, String browser, String url) {
    @Override public String toString() { return "Start[redacted]"; }
  }
  record Request(long revision, Channel channel) {}
  record Grant(long revision, Channel channel, String appId, String open, String union) {
    @Override public String toString() { return "Grant[redacted]"; }
  }

  Start start(String channel, boolean english, String peer, String browserCookie) {
    Channel selected = switch (channel == null ? "" : channel) {
      case "website" -> Channel.WEBSITE;
      case "service" -> Channel.SERVICE;
      default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请求参数无效");
    };
    Application app = config.require(selected,0,false);
    Long count = redis.execute(LIMIT, List.of(PREFIX+"limit:"+digest(String.valueOf(peer))));
    if (count == null) throw disabled();
    if (count > 240) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"请求过于频繁，请稍后重试");
    // Renew the existing HttpOnly browser proof. Each tab still has a separate random
    // one-time state, so starting another login does not invalidate the first tab.
    String attempt = randomId();
    String browser = validId(browserCookie) ? browserCookie : randomId();
    String value = serialize("request",new Request(app.revision(),selected));
    if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(attempt,browser),value,AUTHORIZE))) throw disabled();
    String url = WechatOAuthClient.authorizationUrl(selected,app.appId(),config.callbackUrl,attempt,english);
    return new Start(attempt,browser,url);
  }

  void callback(String attempt, String browser, String code) {
    String id = key(attempt,browser);
    // Atomically spend this state before any network call, including a refusal or a failed exchange.
    Request request = claim(id,"request","exchanging",Request.class);
    try {
      if (code == null || code.isBlank() || "authdeny".equals(code)) throw new Declined();
      Application app = config.require(request.channel,request.revision,false);
      var subject = client.identify(app.appId(),app.secret(),code);
      // Only opaque, application-scoped identity fingerprints survive the token exchange.
      var grant = new Grant(request.revision,request.channel,app.appId(),
          app.appId()+":"+digest("open:"+app.appId()+":"+subject.openId()),
          subject.unionId()==null ? null : digest("union:"+subject.unionId()));
      advance(id,"exchanging",serialize("returned",grant),FINISH);
    } catch (RuntimeException error) {
      release(id,"exchanging");
      throw error;
    }
  }

  Grant returned(String attempt, String browser) {
    return claim(key(attempt,browser),"returned","claiming",Grant.class);
  }

  Grant claimPending(String attempt, String browser) {
    return claim(key(attempt,browser),"pending","claiming",Grant.class);
  }

  long pending(String attempt, String browser, Grant grant) {
    // Report the existing deadline atomically. Reloading a form must not buy another ten minutes.
    return advance(key(attempt,browser),"claiming",serialize("pending",grant),Duration.ZERO);
  }

  void finish(String attempt, String browser) {
    advance(key(attempt,browser),"claiming","",Duration.ZERO);
  }

  void cancel(String attempt, String browser) {
    redis.delete(key(attempt,browser));
  }

  private String key(String attempt, String browser) {
    if (!validId(attempt) || !validId(browser)) throw expired();
    return PREFIX+"flow:"+digest(config.callbackUrl+":"+attempt+":"+browser);
  }

  private String serialize(String stage, Object value) {
    try { return stage+":"+json.writeValueAsString(value); }
    catch (JsonProcessingException invalid) { throw disabled(); }
  }

  private long advance(String id,String from,String next,Duration ttl) {
    Long result = redis.execute(ADVANCE,List.of(id),from,next,Long.toString(ttl.toMillis()));
    if (result == null || result <= 0) throw expired();
    return result;
  }

  private void release(String id,String stage) {
    redis.execute(ADVANCE,List.of(id),stage,"","0");
  }

  private <T> T claim(String id,String stage,String marker,Class<T> type) {
    String value = redis.execute(CLAIM,List.of(id),stage+":",marker);
    if (value == null) throw expired();
    try { return json.readValue(value,type); }
    catch (JsonProcessingException invalid) { throw expired(); }
  }

  private static boolean validId(String id) { return id != null && id.matches("[0-9a-f]{32}"); }
  private static String randomId() { return UUID.randomUUID().toString().replace("-",""); }
  private static String digest(String value) {
    try {
      byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(bytes);
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  static final class Declined extends RuntimeException {}
}
