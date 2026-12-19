package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

class GenerationRateLimiterTest {
  private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

  @Test
  void admitsWhenRedisScriptReturnsOne() {
    StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
    when(redis.execute(any(), anyList(), anyString(), anyString(), anyString())).thenReturn(1L);

    GenerationRateLimiter limiter = new GenerationRateLimiter(redis, 2, 5, 60);

    assertTrue(limiter.tryAcquire(USER_ID));
  }

  @Test
  void rejectsWhenRedisScriptReturnsZero() {
    StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
    when(redis.execute(any(), anyList(), anyString(), anyString(), anyString())).thenReturn(0L);

    GenerationRateLimiter limiter = new GenerationRateLimiter(redis, 2, 5, 60);

    assertFalse(limiter.tryAcquire(USER_ID));
  }

  @Test
  void redisFailureIsFailOpen() {
    StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
    when(redis.execute(any(), anyList(), anyString(), anyString(), anyString()))
        .thenThrow(new IllegalStateException("redis unavailable"));

    GenerationRateLimiter limiter = new GenerationRateLimiter(redis, 2, 5, 60);

    assertTrue(limiter.tryAcquire(USER_ID));
  }

  @Test
  void zeroLimitDisablesAdmissionCheck() {
    StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
    GenerationRateLimiter limiter = new GenerationRateLimiter(redis, 0, 5, 60);

    assertTrue(limiter.tryAcquire(USER_ID));
    verify(redis, never()).execute(any(), anyList(), anyString(), anyString(), anyString());
  }
}
