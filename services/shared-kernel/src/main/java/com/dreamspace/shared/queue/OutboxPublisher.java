package com.dreamspace.shared.queue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import com.dreamspace.shared.operations.OperationsJobRunRecorder;

/** Polls unpublished rows and marks them only after Redis accepts the event. */
@Component
public class OutboxPublisher {
  private final JdbcTemplate jdbc;
  private final StreamPublisher streams;
  private volatile OperationsJobRunRecorder jobs = OperationsJobRunRecorder.disabled();

  public OutboxPublisher(JdbcTemplate jdbc, StreamPublisher streams) { this.jdbc = jdbc; this.streams = streams; }

  @Autowired(required = false)
  void setOperationsJobRunRecorder(OperationsJobRunRecorder recorder) { this.jobs = recorder; }

  @Scheduled(fixedDelayString = "${dream-space.queue.publisher-delay-ms:1000}")
  @Transactional
  public void publishBatch() {
    jobs.run("outbox-publisher", this::publishBatchInternal);
  }

  private void publishBatchInternal() {
    streams.ensureConsumerGroup();
    List<Map<String, Object>> rows = jdbc.queryForList("select id, aggregate_type, aggregate_id, event_type, payload::text payload from outbox_events where published_at is null order by occurred_at, id for update skip locked limit ?", 100);
    for (Map<String, Object> row : rows) {
      UUID id = (UUID) row.get("id");
      try {
        streams.publish(id.toString(), (String) row.get("event_type"), (String) row.get("payload"));
        jdbc.update("update outbox_events set published_at=now(), publish_attempts=publish_attempts+1, last_error=null where id=? and published_at is null", id);
      } catch (RuntimeException ex) {
        jdbc.update("update outbox_events set publish_attempts=publish_attempts+1, last_error=? where id=?", ex.toString(), id);
      }
    }
  }
}
