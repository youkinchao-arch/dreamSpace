package com.dreamspace.admin.auth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AdminAuthServiceTest {
  private JdbcTemplate jdbc;
  private StringRedisTemplate redis;
  private HashOperations<String, Object, Object> hash;

  private AdminAuthService service(String... profiles) {
    var environment = new MockEnvironment();
    environment.setActiveProfiles(profiles);
    return new AdminAuthService("admin", "bootstrap-password", redis, jdbc, environment);
  }

  @BeforeEach
  void setUp() {
    jdbc = mock(JdbcTemplate.class);
    redis = mock(StringRedisTemplate.class);
    hash = mock(HashOperations.class);
    when(redis.opsForHash()).thenReturn(hash);
    when(redis.expire(anyString(), any(Duration.class))).thenReturn(true);
  }

  @Test
  void databaseAccountReceivesOnlyItsActualPermissions() {
    UUID id = UUID.randomUUID();
    String passwordHash = new BCryptPasswordEncoder().encode("secret");
    when(jdbc.queryForList(anyString(), any(Object[].class)))
        .thenReturn(List.of(Map.of("id", id, "employee_no", "E001", "password_hash", passwordHash, "status", "active")))
        .thenReturn(List.of(Map.of("code", "users.read")));

    AdminAuthService service = service("dev");
    AdminAuthService.LoginResult result = service.login("E001", "secret");
    assertEquals("E001", result.employeeNo());
    assertArrayEquals(new String[]{"users.read"}, result.permissions());
    verify(hash).put(anyString(), eq("permissions"), eq("users.read"));
  }

  @Test
  void databaseAccountWithoutRolesIsForbiddenAndDoesNotCreateSession() {
    UUID id = UUID.randomUUID();
    String passwordHash = new BCryptPasswordEncoder().encode("secret");
    when(jdbc.queryForList(anyString(), any(Object[].class)))
        .thenReturn(List.of(Map.of("id", id, "employee_no", "E001", "password_hash", passwordHash, "status", "active")))
        .thenReturn(List.of());
    AdminAuthService service = service("dev");
    assertThrows(AdminAuthService.NoPermissionException.class, () -> service.login("E001", "secret"));
    verifyNoInteractions(hash);
  }

  @Test
  void initialDatabaseFailureAllowsOnlyConfiguredBootstrapAccount() {
    when(jdbc.queryForList(anyString(), any(Object[].class)))
        .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("offline"));
    AdminAuthService service = service("dev");
    AdminAuthService.LoginResult result = service.login("admin", "bootstrap-password");
    assertEquals("admin", result.employeeNo());
    assertThrows(AdminAuthService.DependencyUnavailableException.class,
        () -> service.login("other", "bootstrap-password"));
  }

  @Test
  void productionNeverCreatesConfigurationFallbackSessionsWhenDatabaseIsUnavailable() {
    when(jdbc.queryForList(anyString(), any(Object[].class)))
        .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("offline"));
    AdminAuthService service = service("prod");
    assertThrows(AdminAuthService.DependencyUnavailableException.class,
        () -> service.login("admin", "bootstrap-password"));
    verifyNoInteractions(hash);
  }

  @Test
  void productionRejectsConfiguredCredentialsWhenDatabaseAccountIsMissing() {
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    AdminAuthService service = service("production");
    assertThrows(AdminAuthService.UnauthorizedException.class,
        () -> service.login("admin", "bootstrap-password"));
    verifyNoInteractions(hash);
  }

  @Test
  void developmentStillSupportsAnEmptyDatabase() {
    when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());
    assertEquals("admin", service().login("admin", "bootstrap-password").employeeNo());
  }

  @Test
  void existingDisabledOrChangedAccountNeverFallsBackToConfiguration() {
    String hashValue = new BCryptPasswordEncoder().encode("changed-password");
    when(jdbc.queryForList(anyString(), any(Object[].class)))
        .thenReturn(List.of(Map.of("id", UUID.randomUUID(), "employee_no", "admin",
                                    "password_hash", hashValue, "status", "disabled")))
        .thenReturn(List.of(Map.of("id", UUID.randomUUID(), "employee_no", "admin",
                                    "password_hash", hashValue, "status", "active")));
    var service = service("prod");
    assertThrows(AdminAuthService.UnauthorizedException.class, () -> service.login("admin", "changed-password"));
    assertThrows(AdminAuthService.UnauthorizedException.class, () -> service.login("admin", "bootstrap-password"));
    verifyNoInteractions(hash);
  }
}
