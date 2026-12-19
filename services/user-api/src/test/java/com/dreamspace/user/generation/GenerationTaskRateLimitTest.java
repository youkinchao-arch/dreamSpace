package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class GenerationTaskRateLimitTest {
  private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

  @Test
  void rejectedAdmissionDoesNotWriteTaskLedgerOrOutbox() {
    RateLimitJdbc jdbc = new RateLimitJdbc(100);
    GenerationRateLimiter limiter = mock(GenerationRateLimiter.class);
    when(limiter.tryAcquire(USER_ID)).thenReturn(false);
    when(limiter.retryAfter()).thenReturn(java.time.Duration.ofSeconds(17));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper(), null, limiter);

    assertThrows(GenerationTaskService.RateLimitExceededException.class,
        () -> service.create(USER_ID, "rate-key", request(1)));

    assertTrue(jdbc.updates.isEmpty());
    verify(limiter).tryAcquire(USER_ID);
  }

  @Test
  void duplicateIdempotencyReturnsBeforeAdmissionCheck() {
    RateLimitJdbc jdbc = new RateLimitJdbc(100);
    jdbc.existingTaskId = UUID.randomUUID();
    GenerationRateLimiter limiter = mock(GenerationRateLimiter.class);
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper(), null, limiter);

    GenerationTaskService.TaskView task = service.create(USER_ID, "same-key", request(1));

    assertEquals(jdbc.existingTaskId, task.id());
    verify(limiter, never()).tryAcquire(USER_ID);
  }

  @Test
  void insufficientCreditsReturnsBeforeAdmissionCheck() {
    RateLimitJdbc jdbc = new RateLimitJdbc(0);
    GenerationRateLimiter limiter = mock(GenerationRateLimiter.class);
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper(), null, limiter);

    assertThrows(GenerationTaskService.InsufficientCreditsException.class,
        () -> service.create(USER_ID, "credit-key", request(1)));
    verify(limiter, never()).tryAcquire(USER_ID);
  }

  private static GenerationTaskService.CreateTask request(int count) {
    return new GenerationTaskService.CreateTask("prompt", "1:1", "2K", count, null);
  }

  private static final class RateLimitJdbc extends JdbcTemplate {
    private final long available;
    private final List<String> updates = new ArrayList<>();
    private UUID existingTaskId;

    private RateLimitJdbc(long available) { this.available = available; }

    @Override
    public <T> T queryForObject(String sql, RowMapper<T> mapper, Object... args) {
      try {
        if (sql.contains("from credit_accounts")) {
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(available);
          when(rs.getLong(2)).thenReturn(0L);
          return mapper.mapRow(rs, 0);
        }
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(existingTaskId);
        when(rs.getString("status")).thenReturn("queued");
        when(rs.getString("prompt")).thenReturn("prompt");
        when(rs.getString("aspect_ratio")).thenReturn("1:1");
        when(rs.getString("resolution")).thenReturn("2K");
        when(rs.getInt("image_count")).thenReturn(1);
        when(rs.getLong("reserved_points")).thenReturn(1L);
        when(rs.getLong("charged_points")).thenReturn(0L);
        when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.now());
        when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.now());
        when(rs.getObject("session_id", UUID.class)).thenReturn(UUID.randomUUID());
        return mapper.mapRow(rs, 0);
      } catch (SQLException e) {
        throw new IllegalStateException(e);
      }
    }

    @Override
    public <T> T queryForObject(String sql, Class<T> type, Object... args) {
      return type == String.class ? null : type.cast(UUID.randomUUID());
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
      try {
        if (sql.contains("idempotency_key")) {
          if (existingTaskId == null) return List.of();
          ResultSet rs = mock(ResultSet.class);
          when(rs.getObject(1, UUID.class)).thenReturn(existingTaskId);
          return List.of(mapper.mapRow(rs, 0));
        }
        return List.of();
      } catch (SQLException e) {
        throw new IllegalStateException(e);
      }
    }

    @Override
    public int update(String sql, Object... args) {
      updates.add(sql);
      return 1;
    }
  }
}
