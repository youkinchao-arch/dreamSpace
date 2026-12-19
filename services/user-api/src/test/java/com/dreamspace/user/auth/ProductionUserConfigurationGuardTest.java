package com.dreamspace.user.auth;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ProductionUserConfigurationGuardTest {
  @Test void acceptsExplicitProductionBootstrapValues() {
    assertDoesNotThrow(() -> ProductionUserConfigurationGuard.validate(
        "bootstrap-user", "strong-secret-from-secret-store", "11111111-1111-1111-1111-111111111111"));
  }

  @Test void rejectsDefaultUsername() {
    var error = assertThrows(IllegalStateException.class, () -> ProductionUserConfigurationGuard.validate(
        "demo-user", "strong-secret", "11111111-1111-1111-1111-111111111111"));
    assertFalse(error.getMessage().contains("demo-user"));
  }

  @Test void rejectsDefaultPassword() {
    assertThrows(IllegalStateException.class, () -> ProductionUserConfigurationGuard.validate(
        "bootstrap-user", "demo-pass", "11111111-1111-1111-1111-111111111111"));
  }

  @Test void rejectsDefaultOrMalformedUserId() {
    assertThrows(IllegalStateException.class, () -> ProductionUserConfigurationGuard.validate(
        "bootstrap-user", "strong-secret", "00000000-0000-0000-0000-000000000001"));
    assertThrows(IllegalStateException.class, () -> ProductionUserConfigurationGuard.validate(
        "bootstrap-user", "strong-secret", "not-a-uuid"));
  }
}
