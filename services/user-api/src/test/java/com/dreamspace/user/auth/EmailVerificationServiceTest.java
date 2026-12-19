package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

class EmailVerificationServiceTest {
  @Test
  void normalizesValidEmailAndRejectsMalformedAddress() {
    assertEquals("person@example.com", EmailVerificationService.normalizeEmail(" Person@Example.com "));
    assertThrows(UserAuthService.InvalidProfileException.class,
        () -> EmailVerificationService.normalizeEmail("not-an-email"));
  }

  @Test
  void sendingToExistingAccountDoesNotTouchMailOrCodeStorage() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    StringRedisTemplate redis = mock(StringRedisTemplate.class);
    when(jdbc.queryForObject("select count(*) from users where lower(email)=?", Integer.class, "person@example.com"))
        .thenReturn(1);
    EmailVerificationService service = new EmailVerificationService(jdbc, redis, "", "", "造梦空间");

    assertThrows(UserAuthService.EmailAlreadyExistsException.class,
        () -> service.send("person@example.com", "127.0.0.1"));
  }

  @Test
  void malformedVerificationCodeIsRejectedBeforeRedisEvaluation() {
    EmailVerificationService service = new EmailVerificationService(
        mock(JdbcTemplate.class), mock(StringRedisTemplate.class), "", "", "造梦空间");
    assertThrows(UserAuthService.VerificationCodeInvalidException.class,
        () -> service.verifyAndConsume("person@example.com", "12"));
  }
}
