package com.dreamspace.admin.access;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/access/audits")
public class AdminAuditController {
  private final JdbcTemplate jdbc;
  public AdminAuditController(JdbcTemplate jdbc) { this.jdbc = jdbc; }
  @GetMapping
  public List<Map<String,Object>> list(@RequestParam(defaultValue="50") int limit) {
    int safe = Math.max(1, Math.min(limit, 200));
    return jdbc.queryForList("select id,employee_no,http_method,path,status,request_id,created_at from admin_operation_audits order by created_at desc limit " + safe);
  }
}
