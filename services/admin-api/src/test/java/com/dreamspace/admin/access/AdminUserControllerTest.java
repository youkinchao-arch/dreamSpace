package com.dreamspace.admin.access;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminUserControllerTest {
  private JdbcTemplate jdbc;
  private AdminUserController controller;

  @BeforeEach void setUp() {
    jdbc = mock(JdbcTemplate.class);
    controller = new AdminUserController(jdbc);
  }

  @Test void roleCatalogIsReadOnlyAndReturnsAssignmentCounts() {
    var rows = List.<Map<String,Object>>of(Map.of("code", "OPS_ADMIN", "name", "运营管理员", "assigned_count", 2L));
    when(jdbc.queryForList(startsWith("select r.code,r.name,count"))).thenReturn(rows);

    assertSame(rows, controller.roles());
    verify(jdbc).queryForList(startsWith("select r.code,r.name,count"));
    verifyNoMoreInteractions(jdbc);
  }

  @Test void assigningRolesRejectsEmptySetBeforeWriting() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select count(*) from admin_users"), eq(Integer.class), eq(id))).thenReturn(1);

    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRoles(id, new AdminUserController.RoleAssignment(List.of())));

    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void assigningUnknownRoleRejectsBeforeDeletingExistingAssignments() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select count(*) from admin_users"), eq(Integer.class), eq(id))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("UNKNOWN"))).thenReturn(0);

    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRoles(id, new AdminUserController.RoleAssignment(List.of("UNKNOWN"))));

    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(startsWith("delete from admin_user_roles"), any(Object[].class));
  }

  @Test void rolePermissionEditorKeepsSuperAdminImmutable() {
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("SUPER_ADMIN"))).thenReturn(1);
    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRolePermissions("SUPER_ADMIN", new AdminUserController.PermissionAssignment(List.of("users.read"))));
    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(anyString(), any(Object[].class));
  }

  @Test void rolePermissionEditorRejectsUnknownPermissionBeforeChangingMapping() {
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("OPS_ADMIN"))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from permissions"), eq(Integer.class), eq("missing.write"))).thenReturn(0);
    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRolePermissions("OPS_ADMIN", new AdminUserController.PermissionAssignment(List.of("missing.write"))));
    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(startsWith("delete from role_permissions"), any(Object[].class));
  }

  @Test void credentialRotationPermissionCannotBeAssignedThroughRoleEditor() {
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("OPS_ADMIN"))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from permissions"), eq(Integer.class), eq("models.credentials.rotate"))).thenReturn(0);
    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRolePermissions("OPS_ADMIN", new AdminUserController.PermissionAssignment(List.of("models.credentials.rotate"))));
    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(startsWith("delete from role_permissions"), any(Object[].class));
  }

  @Test void auditPermissionCannotBeAssignedToOrdinaryRoles() {
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("OPS_ADMIN"))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from permissions"), eq(Integer.class), eq("admin.auth"))).thenReturn(0);
    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRolePermissions("OPS_ADMIN", new AdminUserController.PermissionAssignment(List.of("admin.auth"))));
    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(startsWith("delete from role_permissions"), any(Object[].class));
  }

  @Test void assigningPermissionsUpdatesOnlySelectedExistingRole() {
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("OPS_ADMIN"))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from permissions"), eq(Integer.class), eq("users.read"))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from permissions"), eq(Integer.class), eq("users.write"))).thenReturn(1);
    when(jdbc.queryForList(startsWith("select p.code,p.name,(rp.permission_id is not null)"), eq("OPS_ADMIN"))).thenReturn(List.of());
    controller.updateRolePermissions("OPS_ADMIN", new AdminUserController.PermissionAssignment(List.of("users.read", "users.write", "users.read")));
    verify(jdbc).update("delete from role_permissions where role_id=(select id from roles where code=?)", "OPS_ADMIN");
    verify(jdbc).update(contains("where r.code=? and p.code=?"), eq("OPS_ADMIN"), eq("users.read"));
    verify(jdbc).update(contains("where r.code=? and p.code=?"), eq("OPS_ADMIN"), eq("users.write"));
    verify(jdbc).queryForList(startsWith("select p.code,p.name,(rp.permission_id is not null)"), eq("OPS_ADMIN"));
  }

  @Test void cannotRemoveLastActiveSuperAdminRole() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select count(*) from admin_users"), eq(Integer.class), eq(id))).thenReturn(1);
    when(jdbc.queryForObject(contains("select count(*) from roles"), eq(Integer.class), eq("OPS_ADMIN"))).thenReturn(1);
    when(jdbc.queryForObject(contains("select id from roles where code='SUPER_ADMIN' for update"), eq(UUID.class))).thenReturn(UUID.randomUUID());
    when(jdbc.queryForObject(contains("where au.status='active' and r.code='SUPER_ADMIN' and au.id<>?"), eq(Integer.class), eq(id))).thenReturn(0);
    when(jdbc.queryForObject(contains("where au.status='active' and r.code='SUPER_ADMIN'"), eq(Integer.class))).thenReturn(1);
    var error = assertThrows(ResponseStatusException.class,
        () -> controller.updateRoles(id, new AdminUserController.RoleAssignment(List.of("OPS_ADMIN"))));
    assertEquals(400, error.getStatusCode().value());
    var calls = inOrder(jdbc);
    calls.verify(jdbc).queryForObject(contains("select id from roles where code='SUPER_ADMIN' for update"), eq(UUID.class));
    calls.verify(jdbc).queryForObject(contains("where au.status='active' and r.code='SUPER_ADMIN' and au.id<>?"), eq(Integer.class), eq(id));
    calls.verify(jdbc).queryForObject(contains("where au.status='active' and r.code='SUPER_ADMIN'"), eq(Integer.class));
    verify(jdbc, never()).update(startsWith("delete from admin_user_roles"), any(Object[].class));
  }

  @Test void cannotDisableLastActiveSuperAdmin() {
    UUID id = UUID.randomUUID();
    when(jdbc.queryForObject(contains("select count(*) from admin_users"), eq(Integer.class), eq(id))).thenReturn(1);
    when(jdbc.queryForList(contains("where aur.admin_user_id=?"), eq(String.class), eq(id))).thenReturn(List.of("SUPER_ADMIN"));
    when(jdbc.queryForObject(contains("select id from roles where code='SUPER_ADMIN' for update"), eq(UUID.class))).thenReturn(UUID.randomUUID());
    when(jdbc.queryForObject(contains("where au.status='active' and r.code='SUPER_ADMIN' and au.id<>?"), eq(Integer.class), eq(id))).thenReturn(0);
    when(jdbc.queryForObject(contains("where au.status='active' and r.code='SUPER_ADMIN'"), eq(Integer.class))).thenReturn(1);

    var error = assertThrows(ResponseStatusException.class, () -> controller.update(id,
        new AdminUserController.Request("E001", "管理员", null, null, "disabled", null, null)));

    assertEquals(400, error.getStatusCode().value());
    verify(jdbc, never()).update(startsWith("update admin_users set display_name"), any(Object[].class));
  }

  @Test void listQueryIncludesRoleCodesAndNames() {
    when(jdbc.queryForList(contains("role_codes"))).thenReturn(List.of());
    var rows = controller.list();
    assertTrue(rows.isEmpty());
    verify(jdbc).queryForList(contains("role_codes"));
  }
}
