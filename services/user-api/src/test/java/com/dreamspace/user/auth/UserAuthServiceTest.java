package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

class UserAuthServiceTest {
  private StringRedisTemplate redis;
  private HashOperations<String, Object, Object> hashes;
  private UserAuthService service;
  private JdbcTemplate jdbc;

  @SuppressWarnings("unchecked")
  @BeforeEach
  void setUp() {
    redis = mock(StringRedisTemplate.class);
    hashes = mock(HashOperations.class);
    jdbc = mock(JdbcTemplate.class);
    when(redis.opsForHash()).thenReturn(hashes);
    when(jdbc.query(any(String.class), any(org.springframework.jdbc.core.ResultSetExtractor.class),
        any(java.util.UUID.class))).thenAnswer(invocation -> {
          org.springframework.jdbc.core.ResultSetExtractor<?> extractor = invocation.getArgument(1);
          java.sql.ResultSet resultSet = mock(java.sql.ResultSet.class);
          when(resultSet.next()).thenReturn(true);
          when(resultSet.getLong(1)).thenReturn(80L);
          when(resultSet.getLong(2)).thenReturn(100L);
          return extractor.extractData(resultSet);
        });
    service = new UserAuthService("demo-user", "demo-pass",
        java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"), 28800, redis, jdbc);
  }

  @Test
  void loginCreatesExpiringRedisSession() {
    UserAuthService.LoginResult result = service.login("demo-user", "demo-pass", true);

    assertEquals("demo-user", result.username());
    assertEquals(80, result.creditsRemaining());
    assertTrue(result.expiresAt().isAfter(Instant.now()));
    verify(hashes).put(UserAuthService.SESSION_PREFIX + result.token(), "agreementVersion", "V1");
    verify(redis).expire(eq(UserAuthService.SESSION_PREFIX + result.token()), any(Duration.class));
  }

  @Test
  void loginRejectsInvalidCredentialsAndMissingAgreement() {
    assertThrows(UserAuthService.UnauthorizedException.class,
        () -> service.login("demo-user", "wrong", true));
    assertThrows(UserAuthService.AgreementRequiredException.class,
        () -> service.login("demo-user", "demo-pass", false));
  }

  @Test
  void requireReturnsValidSessionAndRejectsExpiredSession() {
    when(hashes.get("dreamspace:user:session:valid", "username")).thenReturn("demo-user");
    when(hashes.get("dreamspace:user:session:valid", "userId"))
        .thenReturn("00000000-0000-0000-0000-000000000001");
    when(hashes.get("dreamspace:user:session:valid", "expiresAt"))
        .thenReturn(Instant.now().plusSeconds(60).toString());
    assertEquals("demo-user", service.require("valid").username());
    assertEquals(80, service.require("valid").creditsRemaining());

    when(hashes.get("dreamspace:user:session:expired", "username")).thenReturn("demo-user");
    when(hashes.get("dreamspace:user:session:expired", "userId"))
        .thenReturn("00000000-0000-0000-0000-000000000001");
    when(hashes.get("dreamspace:user:session:expired", "expiresAt"))
        .thenReturn(Instant.now().minusSeconds(1).toString());
    assertThrows(UserAuthService.UnauthorizedException.class, () -> service.require("expired"));
    verify(redis).delete("dreamspace:user:session:expired");
  }

  @Test
  void requireRejectsSessionAfterUserStatusOrPasswordTimestampChanges() {
    when(hashes.get("dreamspace:user:session:revoked", "username")).thenReturn("demo-user");
    when(hashes.get("dreamspace:user:session:revoked", "userId"))
        .thenReturn("00000000-0000-0000-0000-000000000001");
    when(hashes.get("dreamspace:user:session:revoked", "expiresAt"))
        .thenReturn(Instant.now().plusSeconds(60).toString());
    when(hashes.get("dreamspace:user:session:revoked", "authUpdatedAt"))
        .thenReturn("2026-11-24T00:00:00Z");
    when(jdbc.queryForList(any(String.class), any(Object[].class)))
        .thenReturn(java.util.List.of(java.util.Map.of("status", "banned", "updated_at", java.sql.Timestamp.from(Instant.parse("2026-11-24T00:00:01Z")))));

    assertThrows(UserAuthService.UnauthorizedException.class, () -> service.require("revoked"));
    verify(redis).delete("dreamspace:user:session:revoked");
  }

  @Test
  void verifiedRegistrationConsumesCodeCreatesAccountAndSignsIn() {
    EmailVerificationService verification = mock(EmailVerificationService.class);
    java.util.UUID registeredId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000009");
    when(jdbc.queryForObject("select count(*) from users where lower(email)=?", Integer.class, "new@example.com"))
        .thenReturn(0);
    when(jdbc.queryForObject(eq("insert into users(email,password_hash,status) values(?,?, 'active') returning id"),
        eq(java.util.UUID.class), eq("new@example.com"), org.mockito.ArgumentMatchers.anyString())).thenReturn(registeredId);

    UserAuthService.RegistrationResult result = service.register(
        "New@Example.com", "strong-password", "123456", true, verification);

    assertEquals(registeredId, result.userId());
    assertEquals("new@example.com", result.email());
    assertTrue(result.token() != null && !result.token().isBlank());
    verify(verification).verifyAndConsume("new@example.com", "123456");
    verify(jdbc).update("insert into credit_accounts(user_id) values(?)", registeredId);
  }

  @Test
  void verifiedRegistrationRejectsMissingAgreementBeforeConsumingCode() {
    EmailVerificationService verification = mock(EmailVerificationService.class);
    assertThrows(UserAuthService.AgreementRequiredException.class,
        () -> service.register("new@example.com", "strong-password", "123456", false, verification));
    org.mockito.Mockito.verifyNoInteractions(verification);
  }
}
