package com.dreamspace.host;

import static com.dreamspace.host.HostCheck.*;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Compiled only for management hosts. Use the admin API's encoder before sending anything to JDBC. */
public final class InstallAdmin {
  public static void main(String[] args) {
    HostCheck.run(args, InstallAdmin::initialize);
  }

  private static boolean initialize(Connection db) throws SQLException {
    UUID pending = UUID.fromString(env("DS_INITIAL_ADMIN_ID"));
    UUID role;
    try (var s = db.createStatement()) {
      // The installer's advisory lock cannot exclude a concurrent admin created through the API.
      s.execute("LOCK TABLE public.admin_users IN SHARE ROW EXCLUSIVE MODE");
      try (var row = s.executeQuery("SELECT id FROM public.roles WHERE code='SUPER_ADMIN' FOR KEY SHARE")) {
        require(row.next(), "缺少 SUPER_ADMIN 角色，停止初始化");
        role = row.getObject(1, UUID.class);
      }
      s.execute("""
          INSERT INTO public.permissions(code,name) VALUES ('admin.auth','查看管理操作日志')
          ON CONFLICT (code) DO NOTHING
          """);
      try (var grant = db.prepareStatement("""
          INSERT INTO public.role_permissions(role_id,permission_id)
          SELECT ?,id FROM public.permissions WHERE code='admin.auth'
          ON CONFLICT (role_id,permission_id) DO NOTHING
          """)) {
        grant.setObject(1, role);
        grant.executeUpdate();
      }
      try (var rows = s.executeQuery("SELECT 1 FROM public.admin_users LIMIT 1")) {
        if (rows.next()) return pendingLogin(db, pending, role);
      }
    }

    String employee = env("ADMIN_EMPLOYEE_NO");
    String password = env("ADMIN_PASSWORD");
    require(employee.matches("[a-zA-Z0-9._-]{1,64}")
        && password.codePointCount(0, password.length()) >= 12 && password.getBytes(StandardCharsets.UTF_8).length <= 72
        && !password.equals("ChangeMe2099!"), "管理初始凭据不符合安装要求");
    try (var insert = db.prepareStatement("""
        WITH created AS (
          INSERT INTO public.admin_users(id,employee_no,display_name,password_hash,status)
          VALUES (?, ?, '系统管理员', ?, 'active') RETURNING id
        )
        INSERT INTO public.admin_user_roles(admin_user_id,role_id) SELECT id,? FROM created
        """)) {
      insert.setObject(1, pending);
      insert.setString(2, employee);
      insert.setString(3, new BCryptPasswordEncoder().encode(password));
      insert.setObject(4, role);
      require(insert.executeUpdate() == 1, "无法分配初始超级管理员角色");
    }
    return true;
  }

  // Only retry the same unfinished installation, never a pre-existing or changed account.
  private static boolean pendingLogin(Connection db, UUID pending, UUID role) throws SQLException {
    try (var retry = db.prepareStatement("""
        SELECT u.password_hash FROM public.admin_users u
        JOIN public.admin_user_roles ur ON ur.admin_user_id=u.id
        WHERE u.id=? AND u.employee_no=? AND u.status='active' AND ur.role_id=?
        """)) {
      retry.setObject(1, pending);
      retry.setString(2, env("ADMIN_EMPLOYEE_NO"));
      retry.setObject(3, role);
      try (var row = retry.executeQuery()) {
        return row.next() && new BCryptPasswordEncoder().matches(env("ADMIN_PASSWORD"), row.getString(1));
      }
    }
  }
}
