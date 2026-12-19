package com.dreamspace.shared.credits;

import java.time.Instant;
import java.time.OffsetDateTime;

/** Promotions use the same inclusive-start, exclusive-end boundary in both APIs. */
public final class PricingWindow {
  private PricingWindow() {}
  public static boolean active(OffsetDateTime start, OffsetDateTime end, Instant now) {
    return start != null && end != null && !now.isBefore(start.toInstant()) && now.isBefore(end.toInstant());
  }
}
