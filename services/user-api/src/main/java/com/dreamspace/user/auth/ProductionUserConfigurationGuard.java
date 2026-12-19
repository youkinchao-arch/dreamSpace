package com.dreamspace.user.auth;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Prevents the development bootstrap user from being usable in production. */
@Component
@Profile({"prod", "production"})
public final class ProductionUserConfigurationGuard {
  public ProductionUserConfigurationGuard(
      @Value("${dream-space.user.username:demo-user}") String username,
      @Value("${dream-space.user.password:demo-pass}") String password,
      @Value("${dream-space.user.id:00000000-0000-0000-0000-000000000001}") String userId) {
    validate(username, password, userId);
  }

  static void validate(String username, String password, String userId) {
    if (blank(username) || "demo-user".equals(username.trim())) {
      throw new IllegalStateException("Production user bootstrap username must be explicitly configured");
    }
    if (blank(password) || "demo-pass".equals(password)) {
      throw new IllegalStateException("Production user bootstrap password must be explicitly configured");
    }
    try {
      UUID id = UUID.fromString(userId);
      if (UUID.fromString("00000000-0000-0000-0000-000000000001").equals(id)) {
        throw new IllegalArgumentException();
      }
    } catch (RuntimeException e) {
      throw new IllegalStateException("Production user bootstrap ID must be a valid non-demo UUID");
    }
  }

  private static boolean blank(String value) { return value == null || value.isBlank(); }
}
