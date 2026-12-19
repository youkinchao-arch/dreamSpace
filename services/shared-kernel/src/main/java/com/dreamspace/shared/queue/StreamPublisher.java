package com.dreamspace.shared.queue;

import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.stereotype.Component;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StreamOperations;

@Component
public class StreamPublisher {
  private final StringRedisTemplate redis;
  private final QueueProperties properties;

  public StreamPublisher(StringRedisTemplate redis, QueueProperties properties) {
    this.redis = redis;
    this.properties = properties;
  }

  public RecordId publish(String eventId, String eventType, String payload) {
    return redis.opsForStream().add(StreamRecords.newRecord()
        .in(properties.stream())
        .ofMap(Map.of("event_id", eventId, "event_type", eventType, "payload", payload)));
  }

  public void ensureConsumerGroup() {
    try {
      redis.opsForStream().createGroup(properties.stream(), ReadOffset.latest(), properties.consumerGroup());
    } catch (Exception ignored) {
      // BUSYGROUP means the group already exists; other connection errors surface on read/write.
    }
  }

  public java.util.List<MapRecord<String, Object, Object>> read(String consumerName) {
    StreamOperations<String, Object, Object> ops = redis.opsForStream();
    return ops.read(Consumer.from(properties.consumerGroup(), consumerName),
        org.springframework.data.redis.connection.stream.StreamReadOptions.empty()
        .count(properties.batchSize()).block(java.time.Duration.ofSeconds(2)),
        StreamOffset.create(properties.stream(), ReadOffset.lastConsumed()));
  }

  /** Retry this stable consumer's unacknowledged records before accepting new work. */
  public java.util.List<MapRecord<String, Object, Object>> readPending(String consumerName) {
    return readPending(consumerName, "0");
  }

  /** Read the next page of this consumer's pending entries after the supplied id. */
  public java.util.List<MapRecord<String, Object, Object>> readPending(String consumerName, String afterId) {
    StreamOperations<String, Object, Object> ops = redis.opsForStream();
    return ops.read(Consumer.from(properties.consumerGroup(), consumerName),
        org.springframework.data.redis.connection.stream.StreamReadOptions.empty().count(properties.batchSize()),
        StreamOffset.create(properties.stream(), ReadOffset.from(afterId)));
  }

  public int batchSize() { return properties.batchSize(); }

  public void ack(RecordId id) {
    redis.opsForStream().acknowledge(properties.stream(), properties.consumerGroup(), id);
  }
}
