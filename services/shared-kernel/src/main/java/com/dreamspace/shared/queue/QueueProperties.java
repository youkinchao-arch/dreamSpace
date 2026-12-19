package com.dreamspace.shared.queue;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "dream-space.queue")
public record QueueProperties(
    String stream,
    String consumerGroup,
    long leaseSeconds,
    int batchSize
) {
  public QueueProperties {
    if (stream == null || stream.isBlank()) stream = "dreamspace:generation:tasks";
    if (consumerGroup == null || consumerGroup.isBlank()) consumerGroup = "generation-workers";
    if (leaseSeconds < 1) leaseSeconds = 60;
    if (batchSize < 1) batchSize = 10;
  }
}
