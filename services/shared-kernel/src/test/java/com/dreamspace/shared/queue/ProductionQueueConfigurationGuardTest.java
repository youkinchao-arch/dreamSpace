package com.dreamspace.shared.queue;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ProductionQueueConfigurationGuardTest {
  @Test void acceptsBoundedExplicitConfiguration() {
    assertDoesNotThrow(() -> ProductionQueueConfigurationGuard.validate(
        "dreamspace:generation:tasks", "generation-workers", 60, 10, 2, 8, 32));
  }

  @Test void rejectsMissingNames() {
    assertThrows(IllegalStateException.class, () -> ProductionQueueConfigurationGuard.validate(
        "", "generation-workers", 60, 10, 2, 8, 32));
  }

  @Test void rejectsUnboundedValues() {
    assertThrows(IllegalStateException.class, () -> ProductionQueueConfigurationGuard.validate(
        "stream", "group", 0, 10, 2, 8, 32));
    assertThrows(IllegalStateException.class, () -> ProductionQueueConfigurationGuard.validate(
        "stream", "group", 60, 101, 2, 8, 32));
    assertThrows(IllegalStateException.class, () -> ProductionQueueConfigurationGuard.validate(
        "stream", "group", 60, 10, 0, 8, 32));
    assertThrows(IllegalStateException.class, () -> ProductionQueueConfigurationGuard.validate(
        "stream", "group", 60, 10, 2, 32, 8));
  }
}
