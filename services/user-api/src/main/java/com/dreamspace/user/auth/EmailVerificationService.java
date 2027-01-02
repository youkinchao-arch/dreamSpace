package com.dreamspace.user.auth;

import com.dreamspace.shared.config.SiteBrand;
import com.dreamspace.shared.security.CredentialCipher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import jakarta.mail.internet.InternetAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/** Registration and optional profile email linking have disjoint proofs and share mail delivery limits. */
@Service
public class EmailVerificationService {
  private static final String KEY_PREFIX = "dreamspace:user:email-verification:";
  private static final String COOLDOWN_PREFIX = KEY_PREFIX + "cooldown:";
  private static final String EMAIL_LIMIT_PREFIX = KEY_PREFIX + "email-limit:";
  private static final String IP_LIMIT_PREFIX = KEY_PREFIX + "ip-limit:";
  private static final Duration CODE_TTL = Duration.ofMinutes(10);
  private static final long COOLDOWN_SECONDS = 60;
  private static final long LIMIT_SECONDS = 3600;
  private static final int MAX_ATTEMPTS = 5;
  private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
  private static final DefaultRedisScript<Long> VERIFY_SCRIPT = new DefaultRedisScript<>("""
      local stored = redis.call('HGET', KEYS[1], 'hash')
      if not stored then return -1 end
      local attempts = tonumber(redis.call('HGET', KEYS[1], 'attempts') or '0')
      if attempts >= tonumber(ARGV[1]) then redis.call('DEL', KEYS[1]); return -2 end
      if stored ~= ARGV[2] then
        redis.call('HINCRBY', KEYS[1], 'attempts', 1)
        return -3
      end
      redis.call('DEL', KEYS[1])
      return 1
      """, Long.class);

  private final JdbcTemplate jdbc;
  private final StringRedisTemplate redis;
  private final CredentialCipher cipher;
  private final SecureRandom random = new SecureRandom();
  private final String siteName;

  public EmailVerificationService(
      JdbcTemplate jdbc,
      StringRedisTemplate redis,
      @Value("${ADMIN_CREDENTIAL_ENCRYPTION_KEY:}") String activeKey,
      @Value("${ADMIN_CREDENTIAL_ENCRYPTION_KEY_PREVIOUS:}") String previousKeys,
      @Value("${dream-space.site-name:}") String siteName) {
    this.jdbc = jdbc;
    this.redis = redis;
    this.cipher = new CredentialCipher(activeKey, previousKeys);
    this.siteName = SiteBrand.displayName(siteName, SiteBrand.NAME);
  }

  public void send(String email, String clientIp) {
    String normalized = normalizeEmail(email);
    if (jdbc.queryForObject("select count(*) from users where lower(email)=?", Integer.class, normalized) > 0)
      throw new UserAuthService.EmailAlreadyExistsException();
    issue(normalized, clientIp, KEY_PREFIX + normalized, false);
  }

  void sendBinding(String email, String clientIp, UUID user) {
    String normalized = normalizeEmail(email);
    if (jdbc.queryForObject("select count(*) from users where lower(email)=?", Integer.class, normalized) > 0)
      throw new UserAuthService.EmailAlreadyExistsException();
    issue(normalized, clientIp, bindingKey(normalized, user), true);
  }

  private String bindingKey(String normalized, UUID user) {
    return KEY_PREFIX + "link:" + digest(user + ":" + normalized);
  }

  private void issue(String normalized, String clientIp, String key, boolean binding) {
    String safeIp = clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim();
    long retryAfter = retryAfter(COOLDOWN_PREFIX + normalized);
    if (retryAfter > 0) throw new UserAuthService.VerificationRateLimitException(retryAfter);
    if (!acquireLimit(EMAIL_LIMIT_PREFIX + normalized, 5) || !acquireLimit(IP_LIMIT_PREFIX + safeIp, 20))
      throw new UserAuthService.VerificationRateLimitException(LIMIT_SECONDS);

    Boolean acquired = redis.opsForValue().setIfAbsent(COOLDOWN_PREFIX + normalized, "1", Duration.ofSeconds(COOLDOWN_SECONDS));
    if (!Boolean.TRUE.equals(acquired)) throw new UserAuthService.VerificationRateLimitException(retryAfter(COOLDOWN_PREFIX + normalized));
    String code = String.format(java.util.Locale.ROOT, "%06d", random.nextInt(1_000_000));
    try {
      redis.opsForHash().put(key, "hash", digest(code));
      redis.opsForHash().put(key, "attempts", "0");
      redis.expire(key, CODE_TTL);
      sendMail(normalized, code, binding);
    } catch (RuntimeException failure) {
      redis.delete(key);
      redis.delete(COOLDOWN_PREFIX + normalized);
      throw failure;
    }
  }

  public void verifyAndConsume(String email, String code) {
    consume(KEY_PREFIX + normalizeEmail(email), code);
  }

  void consumeBinding(String email, String code, UUID user) {
    consume(bindingKey(normalizeEmail(email), user), code);
  }

  private void consume(String key, String code) {
    if (code == null || !code.matches("\\d{6}")) throw new UserAuthService.VerificationCodeInvalidException();
    Long result = redis.execute(VERIFY_SCRIPT, List.of(key), Integer.toString(MAX_ATTEMPTS), digest(code));
    if (result == null || result < 0) throw new UserAuthService.VerificationCodeInvalidException();
  }

  static String normalizeEmail(String email) {
    if (email == null) throw new UserAuthService.InvalidProfileException();
    String normalized = email.trim().toLowerCase(java.util.Locale.ROOT);
    try {
      InternetAddress address = new InternetAddress(normalized, true);
      address.validate();
      if (!EMAIL.matcher(normalized).matches() || normalized.length() > 320 || !address.getAddress().equals(normalized)) throw new IllegalArgumentException();
      return normalized;
    } catch (Exception invalid) {
      throw new UserAuthService.InvalidProfileException();
    }
  }

  private boolean acquireLimit(String key, int max) {
    Long value = redis.opsForValue().increment(key);
    if (value != null && value == 1) redis.expire(key, LIMIT_SECONDS, TimeUnit.SECONDS);
    return value != null && value <= max;
  }

  private long retryAfter(String key) {
    Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
    return ttl == null || ttl < 0 ? 0 : ttl;
  }

  void sendMail(String recipient, String code, boolean binding) {
    Map<String, Object> settings = jdbc.queryForMap("select smtp_host,smtp_port,smtp_username,encrypted_password,from_email,from_name,tls_mode from system_mail_settings where id=1");
    String host = String.valueOf(settings.getOrDefault("smtp_host", "")).trim();
    String fromEmail = String.valueOf(settings.getOrDefault("from_email", "")).trim();
    if (host.isBlank() || fromEmail.isBlank()) throw new UserAuthService.MailUnavailableException();
    String password = "";
    if (settings.get("encrypted_password") != null) password = cipher.decrypt(String.valueOf(settings.get("encrypted_password")));
    String username = String.valueOf(settings.getOrDefault("smtp_username", "")).trim();
    if (!username.isBlank() && password.isBlank()) throw new UserAuthService.MailUnavailableException();
    JavaMailSenderImpl sender = new JavaMailSenderImpl();
    sender.setHost(host);
    sender.setPort(((Number) settings.get("smtp_port")).intValue());
    sender.setUsername(username);
    sender.setPassword(password);
    sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
    var properties = sender.getJavaMailProperties();
    properties.put("mail.smtp.auth", Boolean.toString(!username.isBlank()));
    properties.put("mail.smtp.connectiontimeout", "5000");
    properties.put("mail.smtp.timeout", "8000");
    properties.put("mail.smtp.writetimeout", "8000");
    properties.put("mail.smtp.ssl.checkserveridentity", "true");
    properties.put("mail.smtp.ssl.enable", Boolean.toString("ssl".equals(settings.get("tls_mode"))));
    properties.put("mail.smtp.starttls.enable", Boolean.toString("starttls".equals(settings.get("tls_mode"))));
    properties.put("mail.smtp.starttls.required", Boolean.toString("starttls".equals(settings.get("tls_mode"))));
    try {
      var message = sender.createMimeMessage();
      var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
      helper.setFrom(fromEmail, SiteBrand.displayName((String) settings.get("from_name"), siteName));
      helper.setTo(recipient);
      if (binding) {
        helper.setSubject(render("{{site_name}} · 绑定邮箱验证码 / Link your email", code, false));
        helper.setText("绑定邮箱的验证码为 " + code + "，10 分钟内有效。绑定后可用本邮箱和密码登录。"
            + "请勿转发，非本人操作请忽略。\n\n"
            + "Use this code to add email sign-in to your account within 10 minutes. "
            + "Never share this code. If you did not request this, ignore this email.");
      } else {
        Map<String, Object> template = jdbc.queryForMap("select subject,html_body from system_email_templates where event='verification_code' and language='zh-CN'");
        helper.setSubject(render(String.valueOf(template.get("subject")), code, false));
        helper.setText("您的邮箱验证码是 " + code + "，10 分钟内有效。", render(String.valueOf(template.get("html_body")), code, true));
      }
      sender.send(message);
    } catch (Exception failure) {
      throw new UserAuthService.MailUnavailableException();
    }
  }

  private String render(String source, String code, boolean html) {
    String safeSite = html ? escapeHtml(siteName) : siteName.replace("\r", "").replace("\n", "");
    return source.replace("{{site_name}}", safeSite).replace("{{code}}", code).replace("{{expire_minutes}}", "10");
  }

  private static String digest(String code) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8))); }
    catch (Exception failure) { throw new IllegalStateException(failure); }
  }

  private static String escapeHtml(String value) { return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }
}
