package com.dreamspace.shared.queue;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** PostgreSQL-backed idempotency gate used inside the consumer's business transaction. */
@Component
public class DurableInbox {
  private final JdbcTemplate jdbc;

  public DurableInbox(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public boolean begin(String consumerName, UUID eventId) {
    // New events are inserted; previously failed (unprocessed) events may be retried.
    // Completed events remain a no-op, preserving idempotency after Redis redelivery.
    return jdbc.update("""
        insert into inbox_events(consumer_name,event_id) values (?,?)
        on conflict (consumer_name,event_id) do update set last_error=null
        where inbox_events.processed_at is null
        """, consumerName, eventId) == 1;
  }

  public void complete(String consumerName, UUID eventId) {
    jdbc.update("update inbox_events set processed_at=now(), last_error=null where consumer_name=? and event_id=?", consumerName, eventId);
  }

  public void fail(String consumerName, UUID eventId, Throwable error) {
    jdbc.update("update inbox_events set last_error=? where consumer_name=? and event_id=?", error.toString(), consumerName, eventId);
  }
}
