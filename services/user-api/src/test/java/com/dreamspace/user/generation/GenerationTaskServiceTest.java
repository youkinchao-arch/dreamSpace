package com.dreamspace.user.generation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyList;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class GenerationTaskServiceTest {
  private static final UUID USER_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");

  @Test
  void rejectsInvalidResolutionBeforeTouchingTheLedgerEvenWithAnUnknownRatio() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(100L));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    assertThrows(GenerationTaskService.InvalidTaskException.class,
        () -> service.create(USER_ID, "key", new GenerationTaskService.CreateTask(
            "prompt", "5:4", "8K", 1, null)));
    assertTrue(jdbc.updates.isEmpty());
  }

  @Test
  void rejectsPromptsOverThePublicLimitBeforeTouchingTheLedger() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(100L));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    assertThrows(GenerationTaskService.PromptTooLongException.class,
        () -> service.create(USER_ID, "long-prompt", new GenerationTaskService.CreateTask(
            "x".repeat(GenerationTaskService.MAX_PROMPT_LENGTH + 1), "1:1", "2K", 1, null)));
    assertTrue(jdbc.updates.isEmpty());
  }

  @Test
  void rejectsReferenceKeysOutsideIssuedObjectNamespace() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(100L));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    assertThrows(GenerationTaskService.InvalidTaskException.class,
        () -> service.create(USER_ID, "key", new GenerationTaskService.CreateTask(
            "prompt", "1:1", "2K", 1, "uploads/user.png")));
    assertTrue(jdbc.updates.isEmpty());
  }

  @Test
  void rejectsInsufficientAvailableCreditsWithoutWriting() {
    FakeJdbc jdbc = new FakeJdbc(1, List.of(100L));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    assertThrows(GenerationTaskService.InsufficientCreditsException.class,
        () -> service.create(USER_ID, "key", request(2)));
    assertTrue(jdbc.updates.isEmpty());
  }

  @Test
  void reservesCreditsAllocatesOldestGrantsAndCreatesOutboxEvent() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(1L, 10L));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    GenerationTaskService.TaskView task = service.create(USER_ID, "key", request(3));

    assertEquals("queued", task.status());
    assertEquals(3, task.reservedPoints());
    assertEquals(List.of(1L, 2L), jdbc.allocations);
    assertTrue(jdbc.updates.stream().anyMatch(sql -> sql.contains("update credit_accounts")));
    assertTrue(jdbc.updates.stream().anyMatch(sql -> sql.contains("insert into outbox_events")));
  }

  @Test
  void refundGrantsAreIncludedInFifoAllocation() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(25L));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    service.create(USER_ID, "refund-grant-key", request(1));

    assertEquals(List.of(1L), jdbc.allocations);
    assertTrue(jdbc.queries.stream().anyMatch(sql ->
        sql.contains("g.source in ('admin_recharge','refund')")));
  }

  @Test
  void duplicateIdempotencyKeyReturnsExistingTaskWithoutSecondReservation() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(100L));
    jdbc.existingTaskId = UUID.randomUUID();
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper());

    GenerationTaskService.TaskView task = service.create(USER_ID, "same-key", request(2));

    assertEquals(jdbc.existingTaskId, task.id());
    assertTrue(jdbc.updates.isEmpty());
  }

  @Test
  void taggedIdempotentRetryReturnsExistingTaskWithoutSecondReservation() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(100L));
    jdbc.existingTaskId = UUID.randomUUID();
    UUID tag = UUID.randomUUID();
    GenerationTagService tags = mock(GenerationTagService.class);
    when(tags.forTask(jdbc.existingTaskId)).thenReturn(List.of(tag));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper(), null, null, null, null, tags);

    GenerationTaskService.TaskView task = service.create(USER_ID, "tagged-key", taggedRequest(tag));

    assertEquals(jdbc.existingTaskId, task.id());
    assertTrue(jdbc.updates.isEmpty());
    verify(tags, never()).requireEnabled(anyList());
  }

  @Test
  void taggedIdempotentRetryRejectsMetadataDriftWithoutSecondReservation() {
    FakeJdbc jdbc = new FakeJdbc(100, List.of(100L));
    jdbc.existingTaskId = UUID.randomUUID();
    GenerationTagService tags = mock(GenerationTagService.class);
    when(tags.forTask(jdbc.existingTaskId)).thenReturn(List.of(UUID.randomUUID()));
    GenerationTaskService service = new GenerationTaskService(jdbc, new ObjectMapper(), null, null, null, null, tags);

    assertThrows(GenerationTaskService.TagIdempotencyConflictException.class,
        () -> service.create(USER_ID, "tagged-key", taggedRequest(UUID.randomUUID())));
    assertTrue(jdbc.updates.isEmpty());
  }

  private GenerationTaskService.CreateTask taggedRequest(UUID tag) {
    return new GenerationTaskService.CreateTask("test prompt", "1:1", "2K", 1, null,
        null, null, null, null, null, null, null, null, List.of(tag));
  }

  private GenerationTaskService.CreateTask request(int count) {
    return new GenerationTaskService.CreateTask("test prompt", "1:1", "2K", count, null);
  }

  @Test void recyclingLocksOwnedTaskAndDoesNotChangeCredits() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    UUID task=UUID.randomUUID();
    when(jdbc.queryForList(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(task),org.mockito.ArgumentMatchers.eq(USER_ID)))
        .thenReturn(List.of(java.util.Map.of("id",task)));
    new GenerationTaskService(jdbc,new ObjectMapper()).recycle(USER_ID,task);
    org.mockito.Mockito.verify(jdbc).update("update generation_tasks set deleted_at=coalesce(deleted_at,now()) where id=?",task);
    org.mockito.Mockito.verify(jdbc).queryForList("select id from generation_tasks where id=? and user_id=? for update",task,USER_ID);
    org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
  }

  @Test void missingOrForeignTaskCannotBeRecycled() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    assertThrows(GenerationTaskService.TaskNotFoundException.class,
        () -> new GenerationTaskService(jdbc, new ObjectMapper()).recycle(USER_ID, UUID.randomUUID()));
  }

  private static final class FakeJdbc extends JdbcTemplate {
    private final long available;
    private final List<Long> grantPoints;
    private final List<String> updates = new ArrayList<>();
    private final List<Long> allocations = new ArrayList<>();
    private final List<String> queries = new ArrayList<>();
    private UUID existingTaskId;
    private UUID createdTaskId;

    private FakeJdbc(long available, List<Long> grantPoints) {
      this.available = available;
      this.grantPoints = grantPoints;
    }

    @Override
    public <T> T queryForObject(String sql, RowMapper<T> mapper, Object... args) {
      try {
        if (sql.contains("from credit_accounts")) {
          ResultSet rs = mock(ResultSet.class);
          when(rs.getLong(1)).thenReturn(available);
          when(rs.getLong(2)).thenReturn(0L);
          return mapper.mapRow(rs, 0);
        }
        ResultSet rs = taskResultSet(existingTaskId != null ? existingTaskId : createdTaskId);
        return mapper.mapRow(rs, 0);
      } catch (SQLException error) {
        throw new IllegalStateException(error);
      }
    }

    @Override
    public <T> T queryForObject(String sql, Class<T> type, Object... args) {
      return type == String.class ? null : type.cast(UUID.randomUUID());
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
      queries.add(sql);
      try {
        if (sql.contains("from generation_tasks")) {
          if (existingTaskId == null) return List.of();
          ResultSet rs = mock(ResultSet.class);
          when(rs.getObject(1, UUID.class)).thenReturn(existingTaskId);
          return List.of(mapper.mapRow(rs, 0));
        }
        List<T> result = new ArrayList<>();
        for (int index = 0; index < grantPoints.size(); index++) {
          ResultSet rs = mock(ResultSet.class);
          when(rs.getObject(1, UUID.class)).thenReturn(new UUID(0, index + 1));
          when(rs.getLong(2)).thenReturn(grantPoints.get(index));
          result.add(mapper.mapRow(rs, index));
        }
        return result;
      } catch (SQLException error) {
        throw new IllegalStateException(error);
      }
    }

    @Override
    public int update(String sql, Object... args) {
      updates.add(sql);
      if (sql.contains("insert into generation_tasks")) createdTaskId = (UUID) args[0];
      if (sql.contains("insert into credit_allocations")) allocations.add((Long) args[2]);
      return 1;
    }

    private ResultSet taskResultSet(UUID taskId) throws SQLException {
      ResultSet rs = mock(ResultSet.class);
      when(rs.getObject("id", UUID.class)).thenReturn(taskId);
      when(rs.getString("status")).thenReturn("queued");
      when(rs.getString("prompt")).thenReturn("test prompt");
      when(rs.getString("aspect_ratio")).thenReturn("1:1");
      when(rs.getString("resolution")).thenReturn("2K");
      when(rs.getInt("image_count")).thenReturn(3);
      when(rs.getLong("reserved_points")).thenReturn(3L);
      when(rs.getLong("charged_points")).thenReturn(0L);
      when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.now());
      when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(OffsetDateTime.now());
      return rs;
    }
  }
}
