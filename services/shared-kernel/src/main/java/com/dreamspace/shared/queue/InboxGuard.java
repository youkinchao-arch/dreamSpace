package com.dreamspace.shared.queue;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Process-local guard; durable idempotency is enforced by inbox_events in the consumer transaction. */
@Component
public class InboxGuard {
  private final Set<String> seen = ConcurrentHashMap.newKeySet();

  public boolean firstDelivery(String consumerName, String eventId) {
    return seen.add(consumerName + "\u0000" + eventId);
  }
}
