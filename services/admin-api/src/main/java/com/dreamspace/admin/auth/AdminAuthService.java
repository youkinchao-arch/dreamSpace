package com.dreamspace.admin.auth;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AdminAuthService {
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
  private final StringRedisTemplate redis;
  private final String employeeNo;
  private final String passwordHash;
  private final JdbcTemplate jdbc;
  private final boolean production;
  public AdminAuthService(@Value("${dream-space.admin.employee-no:admin}") String employeeNo,
      @Value("${dream-space.admin.password:ChangeMe2099!}") String password,
      StringRedisTemplate redis, JdbcTemplate jdbc, Environment environment) {
    this.production = environment.matchesProfiles("prod", "production");
    this.employeeNo = employeeNo;
    this.passwordHash = production ? null : encoder.encode(password);
    this.redis = redis;
    this.jdbc = jdbc;
  }
  public LoginResult login(String no, String password) {
    if (no == null || no.isBlank() || password == null || password.isBlank()) throw new UnauthorizedException();
    String loginNo = no.trim();
    java.util.List<java.util.Map<String,Object>> rows;
    try {
      rows = jdbc.queryForList("select id,employee_no,password_hash,status from admin_users where employee_no=?", loginNo);
    } catch (org.springframework.dao.DataAccessException unavailable) {
      // Keep the development bootstrap fallback only for the configured account
      // when the initial account lookup itself is unavailable.
      if (!production && employeeNo.equals(loginNo) && encoder.matches(password, passwordHash)) {
        return issueSession(loginNo, allPermissions());
      }
      throw new DependencyUnavailableException();
    }

    if (!rows.isEmpty()) {
      var row = rows.get(0);
      if (!"active".equals(row.get("status"))
          || !encoder.matches(password, String.valueOf(row.get("password_hash")))) {
        throw new UnauthorizedException();
      }
      java.util.List<java.util.Map<String,Object>> permissionRows;
      try {
        permissionRows = jdbc.queryForList("select distinct p.code from permissions p join role_permissions rp on rp.permission_id=p.id join admin_user_roles aur on aur.role_id=rp.role_id where aur.admin_user_id=? order by p.code", row.get("id"));
        if (permissionRows.isEmpty()) throw new NoPermissionException();
        jdbc.update("update admin_users set last_login_at=now() where id=?", row.get("id"));
      } catch (NoPermissionException e) {
        throw e;
      } catch (org.springframework.dao.DataAccessException failure) {
        throw new DependencyUnavailableException();
      }
      String[] permissions = permissionRows.stream().map(x -> String.valueOf(x.get("code"))).toArray(String[]::new);
      return issueSession(String.valueOf(row.get("employee_no")), permissions);
    }

    // Development can still start without a migrated database. Installed production
    // accounts are created transactionally by the host installer and must exist here.
    if (!production && employeeNo.equals(loginNo) && encoder.matches(password, passwordHash)) {
      return issueSession(loginNo, allPermissions());
    }
    throw new UnauthorizedException();
  }

  private LoginResult issueSession(String loginNo, String[] permissions) {
    String token = UUID.randomUUID().toString();
    Instant expires = Instant.now().plusSeconds(28800);
    redis.opsForHash().put("dreamspace:admin:session:" + token, "employeeNo", loginNo);
    redis.opsForHash().put("dreamspace:admin:session:" + token, "permissions", String.join(",", permissions));
    redis.opsForHash().put("dreamspace:admin:session:" + token, "expiresAt", expires.toString());
    redis.expire("dreamspace:admin:session:" + token, java.time.Duration.ofSeconds(28800));
    return new LoginResult(token, loginNo, permissions);
  }
  public Session require(String token) {
    if (token == null || token.isBlank()) throw new UnauthorizedException();
    String key = "dreamspace:admin:session:" + token;
    Object no = redis.opsForHash().get(key, "employeeNo"); Object expiry = redis.opsForHash().get(key, "expiresAt"); Object permissionValue = redis.opsForHash().get(key, "permissions");
    if (no == null || expiry == null) throw new UnauthorizedException();
    Instant expires; try { expires = Instant.parse(expiry.toString()); } catch (Exception e) { throw new UnauthorizedException(); }
    if (expires.isBefore(Instant.now())) { redis.delete(key); throw new UnauthorizedException(); }
    String[] permissions = permissionValue == null || permissionValue.toString().isBlank() ? new String[0] : permissionValue.toString().split(",");
    return new Session(no.toString(), expires, permissions);
  }
  public void logout(String token) { if(token!=null && !token.isBlank()) redis.delete("dreamspace:admin:session:" + token); }
  private static String[] allPermissions() { return new String[]{"dashboard.read","users.read","users.write","entitlements.read","entitlements.write","generation.read","generation.write","models.read","models.write","models.credentials.rotate","models.transfer","access.read","access.write","access.roles.write","operations.read","operations.write","announcements.read","announcements.write","system_settings.read","system_settings.write","admin.auth"}; }
  public record Session(String employeeNo, Instant expiresAt, String[] permissions) {}
  public record LoginResult(String token, String employeeNo, String[] permissions) {}
  public static class UnauthorizedException extends RuntimeException {}
  public static class NoPermissionException extends RuntimeException {}
  public static class DependencyUnavailableException extends RuntimeException {}
}
