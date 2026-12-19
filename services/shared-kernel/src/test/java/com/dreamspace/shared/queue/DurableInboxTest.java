package com.dreamspace.shared.queue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DurableInboxTest {
  @Test void duplicateUsesConflictClauseInsteadOfAbortingTransaction() {
    JdbcTemplate jdbc = mock(JdbcTemplate.class);
    UUID event = UUID.randomUUID();
    String sql = """
        insert into inbox_events(consumer_name,event_id) values (?,?)
        on conflict (consumer_name,event_id) do update set last_error=null
        where inbox_events.processed_at is null
        """;
    when(jdbc.update(sql, "worker", event)).thenReturn(1, 0);
    var inbox = new DurableInbox(jdbc);
    assertTrue(inbox.begin("worker", event));
    assertFalse(inbox.begin("worker", event));
    verify(jdbc, times(2)).update(sql, "worker", event);
  }
}
