package com.dreamspace.user.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/** Consume a purpose-specific proof before checking credentials or sending mail. */
@Service
public class SliderChallengeService {
  static final String PREFIX = "dreamspace:user:slider:";
  static final int MAX_X = SliderArtwork.WIDTH - SliderArtwork.PIECE;
  private static final Pattern ID = Pattern.compile("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}");
  private static final Duration TTL = Duration.ofMinutes(2);
  private static final DefaultRedisScript<Long> LIMIT = new DefaultRedisScript<>("""
      local total = redis.call('INCR', KEYS[1])
      if total == 1 then redis.call('EXPIRE', KEYS[1], 60) end
      if total > tonumber(ARGV[1]) then return math.max(1, redis.call('TTL', KEYS[1])) end
      return 0
      """, Long.class);
  private static final DefaultRedisScript<String> TAKE = new DefaultRedisScript<>("""
      local value = redis.call('GET', KEYS[1])
      if value then redis.call('DEL', KEYS[1]) end
      return value
      """, String.class);
  private final StringRedisTemplate redis;
  private final SecureRandom random = new SecureRandom();

  public SliderChallengeService(StringRedisTemplate redis) { this.redis = redis; }

  public Challenge create(String purpose, String binding, String clientIp) {
    String scope = scope(purpose, binding);
    try {
      // Gate expensive rendering. The socket peer may be a shared reverse proxy.
      limit("peer:" + digest(clientIp == null ? "" : clientIp), 240);
      limit("account:" + scope, 12);
      int answer = random.nextInt(64, MAX_X - 7);
      var art = SliderArtwork.render(random, answer);
      String id = UUID.randomUUID().toString();
      redis.opsForValue().set(PREFIX + id, scope + ":" + answer, TTL);
      return new Challenge(id, art.background(), art.piece(), MAX_X);
    } catch (DataAccessException | java.io.IOException unavailable) {
      throw new UserAuthService.SliderUnavailableException();
    }
  }

  private void limit(String key, int limit) {
    Long seconds = redis.execute(LIMIT, List.of(PREFIX + "rate:" + key), Integer.toString(limit));
    if (seconds == null) throw new UserAuthService.SliderUnavailableException();
    if (seconds > 0) throw new UserAuthService.SliderRateLimitException(seconds);
  }

  public void verify(String purpose, String binding, String challengeId, Integer x) {
    if (challengeId == null || !ID.matcher(challengeId).matches()) throw new UserAuthService.SliderInvalidException();
    String value;
    try {
      value = redis.execute(TAKE, List.of(PREFIX + challengeId));
    } catch (DataAccessException unavailable) {
      throw new UserAuthService.SliderUnavailableException();
    }
    String prefix = scope(purpose, binding) + ":";
    if (value == null || !value.startsWith(prefix) || x == null || x < 0 || x > MAX_X)
      throw new UserAuthService.SliderInvalidException();
    try {
      if (Math.abs(Integer.parseInt(value.substring(prefix.length())) - (long) x) > 4)
        throw new UserAuthService.SliderInvalidException();
    } catch (NumberFormatException invalid) {
      throw new UserAuthService.SliderInvalidException();
    }
  }

  private static String scope(String purpose, String binding) {
    boolean mail = "verification_code".equals(purpose) || "wechat_binding".equals(purpose)
        || "email_link".equals(purpose);
    if (!"login".equals(purpose) && !mail
        || binding == null || binding.isBlank() || binding.length() > 320)
      throw new UserAuthService.SliderInvalidException();
    String account = binding.trim();
    if (mail) account = EmailVerificationService.normalizeEmail(account);
    return purpose + ":" + digest(account.toLowerCase(Locale.ROOT));
  }

  private static String digest(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }

  public record Challenge(String challengeId, String background, String piece, int maxX) {}
}
