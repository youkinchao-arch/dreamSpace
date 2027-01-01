package com.dreamspace.admin.access;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Admin account and RBAC assignment endpoints. */
@RestController
@RequestMapping("/api/admin/access")
public class AdminUserController {
  private static final String ROLE_SELECT = """
      coalesce((select string_agg(r.code, ',' order by case when r.code='SUPER_ADMIN' then 0 else 1 end, r.code)
        from roles r join admin_user_roles aur on aur.role_id=r.id where aur.admin_user_id=au.id),'') role_codes,
      coalesce((select string_agg(r.name, '、' order by case when r.code='SUPER_ADMIN' then 0 else 1 end, r.code)
        from roles r join admin_user_roles aur on aur.role_id=r.id where aur.admin_user_id=au.id),'未分配') role_names
      """;
  private final JdbcTemplate jdbc;
  private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

  public AdminUserController(JdbcTemplate jdbc) { this.jdbc=jdbc; }
  @org.springframework.beans.factory.annotation.Autowired
  public AdminUserController(JdbcTemplate jdbc, @org.springframework.beans.factory.annotation.Value("${dream-space.admin.employee-no:admin}") String ignoredBootstrapEmployeeNo) { this.jdbc=jdbc; }

  @GetMapping("/roles")
  public List<Map<String,Object>> roles() {
    return jdbc.queryForList("select r.code,r.name,count(distinct aur.admin_user_id) assigned_count,(select count(*) from role_permissions rp where rp.role_id=r.id) permission_count from roles r left join admin_user_roles aur on aur.role_id=r.id group by r.id order by case when r.code='SUPER_ADMIN' then 0 else 1 end,r.code");
  }

  @GetMapping("/permissions")
  public List<Map<String,Object>> permissions() {
    return jdbc.queryForList("select code,name from permissions where code not in ('access.roles.write','models.credentials.rotate','models.transfer','admin.auth') order by code");
  }

  @GetMapping("/roles/{code}/permissions")
  public List<Map<String,Object>> rolePermissions(@PathVariable String code) {
    ensureRole(code);
    return jdbc.queryForList("select p.code,p.name,(rp.permission_id is not null) enabled from permissions p left join role_permissions rp on rp.permission_id=p.id and rp.role_id=(select id from roles where code=?) where p.code not in ('access.roles.write','models.credentials.rotate','models.transfer','admin.auth') order by p.code",code);
  }

  @PutMapping("/roles/{code}/permissions") @Transactional
  public List<Map<String,Object>> updateRolePermissions(@PathVariable String code,@RequestBody PermissionAssignment request) {
    ensureRole(code);
    if ("SUPER_ADMIN".equals(code)) throw bad("超级管理员权限固定，不允许编辑");
    List<String> codes = normalizePermissions(request == null ? null : request.permissionCodes());
    for (String permission : codes) ensurePermission(permission);
    jdbc.update("delete from role_permissions where role_id=(select id from roles where code=?)",code);
    for (String permission : codes) jdbc.update("insert into role_permissions(role_id,permission_id) select r.id,p.id from roles r cross join permissions p where r.code=? and p.code=?",code,permission);
    return rolePermissions(code);
  }

  @GetMapping("/users/{id}/roles")
  public List<Map<String,Object>> userRoles(@PathVariable UUID id) {
    if (count("select count(*) from admin_users where id=?",id)==0) throw notFound();
    return jdbc.queryForList("select r.code,r.name from roles r join admin_user_roles aur on aur.role_id=r.id where aur.admin_user_id=? order by case when r.code='SUPER_ADMIN' then 0 else 1 end,r.code",id);
  }

  @PutMapping("/users/{id}/roles") @Transactional
  public List<Map<String,Object>> updateRoles(@PathVariable UUID id,@RequestBody RoleAssignment request) {
    if (count("select count(*) from admin_users where id=?",id)==0) throw notFound();
    List<String> codes = normalizeRoles(request == null ? null : request.roleCodes());
    if (codes.isEmpty()) throw bad("至少分配一个角色");
    for (String code : codes) ensureRole(code);
    protectLastSuperAdmin(id, codes, "active");
    assignRoles(id,codes);
    return userRoles(id);
  }

  @GetMapping("/users")
  public List<Map<String,Object>> list() {
    return jdbc.queryForList("select au.id,au.employee_no,au.display_name,au.email,au.status,au.last_login_at,au.created_at," + ROLE_SELECT + " from admin_users au order by au.employee_no");
  }

  @PostMapping("/users") @Transactional
  public Map<String,Object> create(@RequestBody Request r) {
    validate(r,true);
    if (count("select count(*) from admin_users where employee_no=?",r.employeeNo().trim())>0) throw bad("工号已存在");
    List<String> roles = normalizeRoles(r.roleCodes());
    if (roles.isEmpty()) roles = List.of(normalizeRole(r.roleCode(), "SUPER_ADMIN"));
    for (String role : roles) ensureRole(role);
    UUID id=jdbc.queryForObject("insert into admin_users(employee_no,display_name,email,password_hash,status) values(?,?,?,?,?) returning id",UUID.class,r.employeeNo().trim(),r.displayName().trim(),blank(r.email()),bcrypt.encode(r.password()),status(r.status()));
    assignRoles(id, roles);
    return detail(id);
  }

  @PatchMapping("/users/{id}") @Transactional
  public Map<String,Object> update(@PathVariable UUID id,@RequestBody Request r) {
    if (count("select count(*) from admin_users where id=?",id)==0) throw notFound();
    validate(r,false);
    List<String> roles = normalizeRoles(r.roleCodes());
    if (roles.isEmpty() && r.roleCode()!=null && !r.roleCode().isBlank()) roles = List.of(r.roleCode().trim());
    if (!roles.isEmpty()) for (String role : roles) ensureRole(role);
    String nextStatus = status(r.status());
    if (!roles.isEmpty()) protectLastSuperAdmin(id,roles,nextStatus);
    else if (!"active".equals(nextStatus)) protectLastSuperAdmin(id,currentRoles(id),nextStatus);
    jdbc.update("update admin_users set display_name=?,email=?,status=?,updated_at=now() where id=?",r.displayName().trim(),blank(r.email()),status(r.status()),id);
    if (r.password()!=null&&!r.password().isBlank()) jdbc.update("update admin_users set password_hash=?,updated_at=now() where id=?",bcrypt.encode(r.password()),id);
    if (!roles.isEmpty()) assignRoles(id,roles);
    return detail(id);
  }

  @PostMapping("/users/{id}/reset-password") @Transactional
  public void reset(@PathVariable UUID id,@RequestBody Map<String,String> body) {
    if (count("select count(*) from admin_users where id=?",id)==0) throw notFound(); String p=body==null?null:body.get("password");
    if(p==null||p.length()<8) throw bad("密码至少 8 位"); jdbc.update("update admin_users set password_hash=?,updated_at=now() where id=?",bcrypt.encode(p),id);
  }

  private Map<String,Object> detail(UUID id){return jdbc.queryForMap("select au.id,au.employee_no,au.display_name,au.email,au.status,au.last_login_at,au.created_at," + ROLE_SELECT + " from admin_users au where au.id=?",id);}
  private void assignRoles(UUID id,List<String> roleCodes){
    jdbc.update("delete from admin_user_roles where admin_user_id=?",id);
    for (String roleCode : roleCodes) jdbc.update("insert into admin_user_roles(admin_user_id,role_id) select ?,id from roles where code=?",id,roleCode);
  }
  private void ensureRole(String roleCode){if(count("select count(*) from roles where code=?",roleCode)==0) throw bad("角色不存在");}
  private void ensurePermission(String permissionCode){if(count("select count(*) from permissions where code=? and code not in ('access.roles.write','models.credentials.rotate','models.transfer','admin.auth')",permissionCode)==0) throw bad("权限不存在或不可分配");}
  private List<String> currentRoles(UUID id){return jdbc.queryForList("select r.code from roles r join admin_user_roles aur on aur.role_id=r.id where aur.admin_user_id=?",String.class,id);}
  private void protectLastSuperAdmin(UUID id,List<String> nextRoles,String nextStatus){
    jdbc.queryForObject("select id from roles where code='SUPER_ADMIN' for update",UUID.class);
    if ("active".equals(nextStatus) && nextRoles.contains("SUPER_ADMIN")) return;
    Integer remaining = jdbc.queryForObject("select count(distinct au.id) from admin_users au join admin_user_roles aur on aur.admin_user_id=au.id join roles r on r.id=aur.role_id where au.status='active' and r.code='SUPER_ADMIN' and au.id<>?",Integer.class,id);
    Integer existing = jdbc.queryForObject("select count(distinct au.id) from admin_users au join admin_user_roles aur on aur.admin_user_id=au.id join roles r on r.id=aur.role_id where au.status='active' and r.code='SUPER_ADMIN'",Integer.class);
    if (existing != null && existing > 0 && (remaining == null || remaining == 0)) throw bad("不能移除或停用最后一个正常状态的超级管理员");
  }
  private int count(String sql,Object... a){return jdbc.queryForObject(sql,Integer.class,a);}
  private static String blank(String s){return s==null||s.isBlank()?null:s.trim();}
  private static String status(String s){return Set.of("active","disabled").contains(s)?s:"active";}
  private static String normalizeRole(String s,String fallback){return s==null||s.isBlank()?fallback:s.trim();}
  private static List<String> normalizeRoles(List<String> values){
    if (values==null) return new ArrayList<>();
    return values.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).distinct().limit(8).toList();
  }
  private static List<String> normalizePermissions(List<String> values){
    if (values==null) throw bad("权限列表不能为空");
    return values.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).distinct().limit(128).toList();
  }
  private static void validate(Request r,boolean password){if(r==null||r.employeeNo()==null||r.employeeNo().isBlank()||r.displayName()==null||r.displayName().isBlank()||(password&&(r.password()==null||r.password().length()<8)))throw bad("工号参数无效");}
  private static ResponseStatusException bad(String m){return new ResponseStatusException(HttpStatus.BAD_REQUEST,m);} private static ResponseStatusException notFound(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"工号不存在");}
  public record Request(String employeeNo,String displayName,String email,String password,String status,String roleCode,List<String> roleCodes){}
  public record RoleAssignment(List<String> roleCodes){}
  public record PermissionAssignment(List<String> permissionCodes){}
}
