package com.dreamspace.user.auth;

import com.dreamspace.user.entitlement.RewardService;
import java.time.Duration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAuthService {
  static final String SESSION_PREFIX = "dreamspace:user:session:";
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
  private final StringRedisTemplate redis;
  private final JdbcTemplate jdbc;
  private final RewardService rewards;
  private final String username;
  private final UUID userId;
  private final String passwordHash;
  private final long sessionSeconds;

  public UserAuthService(
      @Value("${dream-space.user.username:demo-user}") String username,
      @Value("${dream-space.user.password:demo-pass}") String password,
      @Value("${dream-space.user.id:00000000-0000-0000-0000-000000000001}") UUID userId,
      @Value("${dream-space.user.session-seconds:28800}") long sessionSeconds,
      StringRedisTemplate redis,
      JdbcTemplate jdbc, RewardService rewards) {
    this.rewards = rewards;
    this.username = username;
    this.userId = userId;
    this.passwordHash = encoder.encode(password);
    this.sessionSeconds = sessionSeconds;
    this.redis = redis;
    this.jdbc = jdbc;
  }

  public LoginResult login(String suppliedUsername, String suppliedPassword) {
    UUID loginUserId = userId;
    String loginUsername = username;
    String loginHash = passwordHash;
    var rows = jdbc.queryForList("select id,email,password_hash,status,updated_at from users where lower(email)=lower(?)", suppliedUsername == null ? "" : suppliedUsername.trim());
    Instant loginAuthUpdatedAt = null;
    if (!rows.isEmpty()) {
      var row = rows.get(0);
      if (!"active".equals(row.get("status"))) throw new UnauthorizedException();
      loginUserId = (UUID) row.get("id"); loginUsername = String.valueOf(row.get("email")); loginHash = String.valueOf(row.get("password_hash"));
      loginAuthUpdatedAt = timestampInstant(row.get("updated_at"));
    } else if (username.equals(suppliedUsername)) {
      var configuredRows = jdbc.queryForList("select status,updated_at from users where id=?", userId);
      if (!configuredRows.isEmpty()) {
        if (!"active".equals(String.valueOf(configuredRows.get(0).get("status")))) throw new UnauthorizedException();
        loginAuthUpdatedAt = timestampInstant(configuredRows.get(0).get("updated_at"));
      }
    }
    if ((!username.equals(suppliedUsername) && rows.isEmpty()) || suppliedPassword == null || !encoder.matches(suppliedPassword, loginHash)) throw new UnauthorizedException();
    String token = UUID.randomUUID().toString();
    Instant expiresAt = Instant.now().plusSeconds(sessionSeconds);
    String key = SESSION_PREFIX + token;
    redis.opsForHash().put(key, "username", loginUsername);
    redis.opsForHash().put(key, "userId", loginUserId.toString());
    if (loginAuthUpdatedAt != null) redis.opsForHash().put(key, "authUpdatedAt", loginAuthUpdatedAt.toString());
    redis.opsForHash().put(key, "expiresAt", expiresAt.toString());
    redis.expire(key, Duration.ofSeconds(sessionSeconds));
    Credits credits = credits(loginUserId);
    return new LoginResult(token, loginUserId, loginUsername, expiresAt,
        credits.remaining(), credits.total());
  }

  @Transactional
  public RegistrationResult register(String email, String password, String verificationCode, boolean agreementAccepted,
                                     EmailVerificationService verification, String invitationCode) {
    if (!agreementAccepted) throw new AgreementRequiredException();
    validateCredentials(email, password);
    String normalizedEmail = EmailVerificationService.normalizeEmail(email);
    if (jdbc.queryForObject("select count(*) from users where lower(email)=?", Integer.class, normalizedEmail) > 0) throw new EmailAlreadyExistsException();
    UUID inviter = rewards.inviter(invitationCode, normalizedEmail);
    verification.verifyAndConsume(normalizedEmail, verificationCode);
    UUID id = createAccount(normalizedEmail, encoder.encode(password), inviter);
    return issueSession(id, normalizedEmail, true);
  }

  UUID createExternalAccount(boolean agreementAccepted, String invitationCode) {
    if (!agreementAccepted) throw new AgreementRequiredException();
    return createAccount(null, null, rewards.inviter(invitationCode, null));
  }

  private UUID createAccount(String email, String hash, UUID inviter) {
    UUID id;
    try {
      id = jdbc.queryForObject("insert into users(email,password_hash,status) values(?,?, 'active') returning id", UUID.class, email, hash);
    } catch (DuplicateKeyException race) {
      if (email == null) throw race;
      throw new EmailAlreadyExistsException();
    }
    RegistrationConsent.record(jdbc,id);
    jdbc.update("insert into credit_accounts(user_id) values(?)", id);
    if (inviter != null) rewards.onRegistration(inviter, id);
    return id;
  }

  void auditIdentity(UUID id, String method, String action) {
    jdbc.update("insert into user_identity_audits(user_id,method,action) values(?,?,?)", id, method, action);
  }

  // No transaction or database lock is held while sending mail.
  public void sendEmailLinkCode(String token, String email, String peer, EmailVerificationService verification) {
    UUID id = require(token).userId();
    requireUnlinkedEmail(id, false);
    verification.sendBinding(email,peer,id);
  }

  @Transactional
  public RegistrationResult linkEmail(String token, String email, String password, String code,
                                      EmailVerificationService verification) {
    UUID id = require(token).userId();
    validateCredentials(email,password);
    if (password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) throw new InvalidProfileException();
    String normalized = EmailVerificationService.normalizeEmail(email);
    requireUnlinkedEmail(id, true);
    if (jdbc.queryForObject("select count(*) from users where lower(email)=?",Integer.class,normalized) > 0)
      throw new EmailAlreadyExistsException();
    verification.consumeBinding(normalized,code,id);
    try {
      // Invalidate older sessions, including the initiating one, only on commit.
      if (jdbc.update("""
          update users set email=?, password_hash=?, updated_at=greatest(clock_timestamp(),updated_at+interval '1 microsecond')
          where id=? and email is null and status='active'
          """, normalized,encoder.encode(password),id) != 1) throw new InvalidProfileException();
    } catch (DuplicateKeyException race) {
      throw new EmailAlreadyExistsException();
    }
    auditIdentity(id,"email","link");
    return issueSession(id,normalized,false);
  }

  private void requireUnlinkedEmail(UUID id, boolean lock) {
    var rows = jdbc.queryForList("select email from users where id=? and status='active'" + (lock ? " for update" : ""),id);
    if (rows.isEmpty()) throw new UnauthorizedException();
    if (rows.getFirst().get("email") != null) throw new InvalidProfileException();
  }

  public Profile profile(String token) { return profile(require(token).userId()); }

  @Transactional
  public Profile updateIdentity(String token, String nickname, String biography) {
    UUID id = require(token).userId();
    String name = nickname == null ? "" : nickname.strip();
    String bio = biography == null ? "" : biography.strip();
    if (name.codePointCount(0, name.length()) < 2 || name.codePointCount(0, name.length()) > 24
        || bio.codePointCount(0, bio.length()) > 120
        || name.codePoints().anyMatch(Character::isISOControl)
        || bio.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n'))
      throw new InvalidIdentityException();
    var previous = jdbc.queryForMap("select nickname,biography from users where id=? for update", id);
    var changed = new java.util.ArrayList<String>();
    if (!name.equals(previous.get("nickname"))) changed.add("nickname");
    if (!bio.equals(previous.get("biography"))) changed.add("biography");
    if (!changed.isEmpty()) {
      jdbc.update("update users set nickname=?,biography=?,profile_updated_at=now() where id=?", name, bio, id);
      jdbc.update("insert into user_profile_audits(user_id,changed_fields) values(?,?::text[])", id,
          "{" + String.join(",", changed) + "}");
    }
    return profile(id);
  }

  @Transactional
  public Profile updateProfile(String token, String email, String password, String currentPassword) {
    UUID id = require(token).userId();
    if (email == null || email.isBlank() || !email.contains("@")) throw new InvalidProfileException();
    if (jdbc.queryForObject("select count(*) from users where lower(email)=lower(?) and id<>?", Integer.class, email.trim(), id) > 0) throw new EmailAlreadyExistsException();
    if (jdbc.update("update users set email=?,updated_at=now() where id=? and email is not null", email.trim(), id) != 1)
      throw new InvalidProfileException();
    if (password != null && !password.isBlank()) updatePassword(token, currentPassword, password);
    return profile(id);
  }

  public void updatePassword(String token, String currentPassword, String newPassword) {
    UUID id = require(token).userId();
    String currentHash = jdbc.queryForObject("select password_hash from users where id=?", String.class, id);
    if (currentHash == null || currentPassword == null || !encoder.matches(currentPassword, currentHash)) throw new CurrentPasswordInvalidException();
    if (newPassword == null || newPassword.length() < 8 || newPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) throw new InvalidProfileException();
    jdbc.update("update users set password_hash=?,updated_at=now() where id=?", encoder.encode(newPassword), id);
  }

  public String avatarKey(String token) {
    UUID id = require(token).userId();
    return jdbc.query("select avatar_object_key from users where id=?", rs -> rs.next() ? rs.getString(1) : null, id);
  }

  public void setAvatarKey(String token, String key) {
    jdbc.update("update users set avatar_object_key=? where id=?", key, require(token).userId());
  }

  public void clearAvatar(String token) {
    jdbc.update("update users set avatar_object_key=null where id=?", require(token).userId());
  }

  public Session require(String token) {
    if (token == null || token.isBlank()) throw new UnauthorizedException();
    String key = SESSION_PREFIX + token;
    Object storedUsername = redis.opsForHash().get(key, "username");
    Object storedUserId = redis.opsForHash().get(key, "userId");
    Object storedExpiry = redis.opsForHash().get(key, "expiresAt");
    if (storedUsername == null || storedUserId == null || storedExpiry == null) throw new UnauthorizedException();
    Instant expiresAt;
    try {
      expiresAt = Instant.parse(storedExpiry.toString());
    } catch (RuntimeException invalid) {
      redis.delete(key);
      throw new UnauthorizedException();
    }
    if (!expiresAt.isAfter(Instant.now())) {
      redis.delete(key);
      throw new UnauthorizedException();
    }
    UUID sessionUserId = UUID.fromString(storedUserId.toString());
    Object storedAuthUpdatedAt = redis.opsForHash().get(key, "authUpdatedAt");
    if (storedAuthUpdatedAt != null) {
      var current = jdbc.queryForList("select status,updated_at from users where id=?", sessionUserId);
      if (current.isEmpty() || !"active".equals(String.valueOf(current.get(0).get("status")))
          || !Instant.parse(storedAuthUpdatedAt.toString()).equals(timestampInstant(current.get(0).get("updated_at")))) {
        redis.delete(key);
        throw new UnauthorizedException();
      }
    }
    Credits credits = credits(sessionUserId);
    return new Session(sessionUserId, storedUsername.toString(), expiresAt,
        credits.remaining(), credits.total());
  }

  public void logout(String token) {
    if (token != null && !token.isBlank()) redis.delete(SESSION_PREFIX + token);
  }

  // Binding requires an active, real database account. Never use the configured demo login.
  UUID verifyExistingAccount(String email, String password) {
    var rows = jdbc.queryForList("""
        select id,password_hash from users where lower(email)=? and status='active' for update
        """, EmailVerificationService.normalizeEmail(email));
    if (rows.size() != 1 || password == null || password.isEmpty()
        || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
        || !encoder.matches(password,(String) rows.getFirst().get("password_hash")))
      throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"账号或密码错误");
    return (UUID) rows.getFirst().get("id");
  }

  RegistrationResult issueSession(UUID accountUserId, String email, boolean agreementAccepted) {
    String loginUsername = email == null ? accountUserId.toString() : email;
    String token = UUID.randomUUID().toString();
    Instant expiresAt = Instant.now().plusSeconds(sessionSeconds);
    String key = SESSION_PREFIX + token;
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override public void afterCompletion(int status) {
          if (status != STATUS_COMMITTED) redis.delete(key);
        }
      });
    }
    redis.opsForHash().put(key, "username", loginUsername);
    redis.opsForHash().put(key, "userId", accountUserId.toString());
    Instant updated = timestampInstant(jdbc.queryForObject("select updated_at from users where id=?", java.sql.Timestamp.class, accountUserId));
    if (updated != null) redis.opsForHash().put(key, "authUpdatedAt", updated.toString());
    if (agreementAccepted) redis.opsForHash().put(key, "agreementVersion", RegistrationConsent.EDITION);
    redis.opsForHash().put(key, "expiresAt", expiresAt.toString());
    if (!Boolean.TRUE.equals(redis.expire(key, Duration.ofSeconds(sessionSeconds)))) {
      throw new IllegalStateException("Registration session unavailable");
    }
    Credits credits = credits(accountUserId);
    return new RegistrationResult(accountUserId, email, token, expiresAt, credits.remaining(), credits.total());
  }

  private Credits credits(UUID accountUserId) {
    Credits credits = jdbc.query("""
        select ca.available_points,
               coalesce(sum(cg.granted_points), ca.available_points + ca.frozen_points)
        from credit_accounts ca
        left join credit_grants cg on cg.user_id=ca.user_id
        where ca.user_id=?
        group by ca.available_points, ca.frozen_points
        """, rs -> rs.next() ? new Credits(rs.getLong(1), rs.getLong(2)) : null, accountUserId);
    if (credits == null) throw new CreditsUnavailableException();
    return credits;
  }

  private Profile profile(UUID id) {
    return jdbc.query("select u.id,u.email,u.status,u.created_at,u.avatar_object_key,u.nickname,u.biography,ca.available_points,ca.frozen_points from users u join credit_accounts ca on ca.user_id=u.id where u.id=?", rs -> rs.next() ? new Profile(id, rs.getString("email"), rs.getString("status"), rs.getTimestamp("created_at").toInstant(), rs.getLong("available_points"), rs.getLong("frozen_points"), rs.getString("avatar_object_key") != null,
        rs.getString("nickname") == null ? "用户" + id.toString().replace("-", "").substring(24) : rs.getString("nickname"),
        rs.getString("biography")) : null, id);
  }

  private static void validateCredentials(String email, String password) { if (email == null || !email.contains("@") || email.length() > 320 || password == null || password.length() < 8) throw new InvalidProfileException(); }

  private static Instant timestampInstant(Object value) {
    if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
    if (value instanceof java.time.OffsetDateTime offset) return offset.toInstant();
    if (value instanceof java.time.Instant instant) return instant;
    if (value == null) return null;
    try { return Instant.parse(String.valueOf(value)); }
    catch (RuntimeException invalid) { return null; }
  }

  private record Credits(long remaining, long total) {}

  public record LoginResult(String token, UUID userId, String username, Instant expiresAt,
                            long creditsRemaining, long creditsTotal) {}
  public record Session(UUID userId, String username, Instant expiresAt,
                        long creditsRemaining, long creditsTotal) {}
  public record RegistrationResult(UUID userId, String email, String token, Instant expiresAt, long creditsRemaining, long creditsTotal) {}
  public record Profile(UUID userId, String email, String status, Instant createdAt, long availablePoints, long frozenPoints, boolean avatarAvailable, String nickname, String biography) {}
  public static class InvalidIdentityException extends RuntimeException {}
  public static class UnauthorizedException extends RuntimeException {}
  public static class AgreementRequiredException extends RuntimeException {}
  public static class CreditsUnavailableException extends RuntimeException {}
  public static class EmailAlreadyExistsException extends RuntimeException {}
  public static class InvalidProfileException extends RuntimeException {}
  public static class CurrentPasswordInvalidException extends RuntimeException {}
  public static class VerificationCodeInvalidException extends RuntimeException {}
  public static class SliderUnavailableException extends RuntimeException {}
  public static class SliderInvalidException extends RuntimeException {}
  public static class SliderRateLimitException extends RuntimeException {
    private final long retryAfterSeconds;
    public SliderRateLimitException(long retryAfterSeconds) { this.retryAfterSeconds = Math.max(1, retryAfterSeconds); }
    public long retryAfterSeconds() { return retryAfterSeconds; }
  }
  public static class VerificationRateLimitException extends RuntimeException {
    private final long retryAfterSeconds;
    public VerificationRateLimitException(long retryAfterSeconds) { this.retryAfterSeconds = Math.max(1, retryAfterSeconds); }
    public long retryAfterSeconds() { return retryAfterSeconds; }
  }
  public static class MailUnavailableException extends RuntimeException {}
}
