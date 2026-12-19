package com.dreamspace.admin.operations;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/announcements")
public class AnnouncementAdminController {
  private final JdbcTemplate jdbc;
  public AnnouncementAdminController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @GetMapping
  public List<Map<String,Object>> list() {
    return jdbc.queryForList("select id,title,content,level,status,starts_at,ends_at,created_by,created_at,updated_at,published_at from announcements order by created_at desc");
  }

  @PostMapping
  @Transactional
  public Map<String,Object> create(@RequestBody AnnouncementRequest request, HttpServletRequest http) {
    validate(request);
    UUID id = jdbc.queryForObject("insert into announcements(title,content,level,status,starts_at,ends_at,created_by) values(?,?,?,?,?,?,?) returning id",
        UUID.class, request.title().trim(), request.content().trim(), level(request.level()), "draft", timeOrNow(request.startsAt()), time(request.endsAt()), actor(http));
    return detail(id);
  }

  @PatchMapping("/{id}")
  @Transactional
  public Map<String,Object> update(@PathVariable UUID id, @RequestBody AnnouncementRequest request) {
    validate(request); ensure(id);
    jdbc.update("update announcements set title=?,content=?,level=?,starts_at=?,ends_at=?,updated_at=now() where id=? and status<>'archived'",
        request.title().trim(), request.content().trim(), level(request.level()), timeOrNow(request.startsAt()), time(request.endsAt()), id);
    return detail(id);
  }

  @PostMapping("/{id}/publish")
  @Transactional
  public Map<String,Object> publish(@PathVariable UUID id) {
    ensure(id);
    int changed = jdbc.update("update announcements set status='published',published_at=coalesce(published_at,now()),updated_at=now() where id=? and status<>'archived'", id);
    if (changed == 0) throw bad("已归档公告不能发布");
    return detail(id);
  }

  @PostMapping("/{id}/archive")
  @Transactional
  public Map<String,Object> archive(@PathVariable UUID id) {
    ensure(id);
    jdbc.update("update announcements set status='archived',updated_at=now() where id=?", id);
    return detail(id);
  }

  private Map<String,Object> detail(UUID id) { return jdbc.queryForMap("select id,title,content,level,status,starts_at,ends_at,created_by,created_at,updated_at,published_at from announcements where id=?", id); }
  private void ensure(UUID id) { if (jdbc.queryForObject("select count(*) from announcements where id=?", Integer.class, id) == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "公告不存在"); }
  private static String actor(HttpServletRequest req) { Object v=req.getAttribute("dreamspace.admin.employeeNo"); return v == null ? "unknown" : String.valueOf(v); }
  private static String level(String v) { if (v == null || v.isBlank()) return "info"; if (!List.of("info","warning","critical").contains(v)) throw bad("公告级别无效"); return v; }
  private static Timestamp timeOrNow(String v) { return (v == null || v.isBlank()) ? Timestamp.from(java.time.Instant.now()) : time(v); }
  private static Timestamp time(String v) { if (v == null || v.isBlank()) return null; try { return Timestamp.from(OffsetDateTime.parse(v).toInstant()); } catch (Exception e) { throw bad("公告时间格式无效"); } }
  private static void validate(AnnouncementRequest r) {
    if (r == null || r.title() == null || r.title().isBlank() || r.title().length() > 200
        || r.content() == null || r.content().isBlank() || r.content().length() > 10000) throw bad("公告内容无效");
    level(r.level());
    Timestamp startsAt = timeOrNow(r.startsAt());
    Timestamp endsAt = time(r.endsAt());
    if (endsAt != null && !endsAt.after(startsAt)) throw bad("结束时间必须晚于开始时间");
  }
  private static ResponseStatusException bad(String m) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, m); }
  public record AnnouncementRequest(String title, String content, String level, String startsAt, String endsAt) {}
}
