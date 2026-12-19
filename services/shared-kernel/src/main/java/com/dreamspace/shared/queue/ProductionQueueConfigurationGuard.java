package com.dreamspace.shared.queue;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;

/** Requires explicit, bounded queue settings in production. */
@Profile({"prod", "production"})
public final class ProductionQueueConfigurationGuard {
  public ProductionQueueConfigurationGuard(
      @Value("${QUEUE_STREAM:}") String stream,
      @Value("${QUEUE_GROUP:}") String consumerGroup,
      @Value("${QUEUE_LEASE_SECONDS:0}") long leaseSeconds,
      @Value("${QUEUE_BATCH_SIZE:0}") int batchSize,
      @Value("${CONCURRENCY_PER_USER:2}") int perUser,
      @Value("${CONCURRENCY_PER_NODE:0}") int perNode,
      @Value("${CONCURRENCY_PLATFORM:0}") int platform) {
    validate(stream, consumerGroup, leaseSeconds, batchSize, perUser, perNode, platform);
  }

  static void validate(String stream, String consumerGroup, long leaseSeconds, int batchSize,
      int perUser, int perNode, int platform) {
    if (blank(stream) || blank(consumerGroup)) {
      throw new IllegalStateException("Production queue stream and consumer group are required");
    }
    if (leaseSeconds < 1 || leaseSeconds > 3600) {
      throw new IllegalStateException("Production queue lease must be between 1 and 3600 seconds");
    }
    if (batchSize < 1 || batchSize > 100) {
      throw new IllegalStateException("Production queue batch size must be between 1 and 100");
    }
    if (perUser < 1 || perUser > 256 || perNode < 1 || perNode > 256
        || platform < Math.max(perUser, perNode) || platform > 10000) {
      throw new IllegalStateException("Production per-user, per-node, and platform concurrency limits are invalid");
    }
  }

  private static boolean blank(String value) { return value == null || value.isBlank(); }
}
