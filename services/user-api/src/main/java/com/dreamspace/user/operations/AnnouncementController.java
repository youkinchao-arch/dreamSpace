package com.dreamspace.user.operations;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/user/announcements")
public class AnnouncementController {
  private final JdbcTemplate jdbc;
  public AnnouncementController(JdbcTemplate jdbc) { this.jdbc = jdbc; }
  @GetMapping
  public List<Map<String,Object>> list() {
    return jdbc.queryForList("select id,title,content,level,starts_at,ends_at,published_at from announcements where status='published' and starts_at<=now() and (ends_at is null or ends_at>now()) order by published_at desc nulls last, starts_at desc limit 50");
  }
}
