package com.dreamspace.user.generation;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
public class GenerationSessionService {
  private final JdbcTemplate jdbc;
  private final com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle;
  public GenerationSessionService(JdbcTemplate jdbc) { this(jdbc,null); }
  @org.springframework.beans.factory.annotation.Autowired
  public GenerationSessionService(JdbcTemplate jdbc,com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle) { this.jdbc=jdbc;this.lifecycle=lifecycle; }

  // Same per-user lock as task creation: restores in multiple tabs cannot split ownership.
  @Transactional
  public List<Map<String, Object>> restore(UUID user, List<LegacySession> legacy) {
    jdbc.queryForList("select user_id from credit_accounts where user_id=? for update", user);
    if (legacy == null || legacy.size() > 1000) throw new GenerationTaskService.InvalidTaskException();
    var seen = new java.util.HashSet<UUID>();
    var ambiguous = new java.util.HashSet<UUID>();
    for (var group : legacy) {
      if (group == null || group.taskIds() == null || group.taskIds().size() > 1000 || group.taskIds().stream().anyMatch(java.util.Objects::isNull)) throw new GenerationTaskService.InvalidTaskException();
      for (UUID id : group.taskIds()) if (!seen.add(id)) ambiguous.add(id);
    }
    for (var group : legacy) {
      UUID session = UUID.randomUUID();
      boolean created = false;
      for (UUID task : group.taskIds()) {
        if (ambiguous.contains(task)) continue;
        var ids = jdbc.queryForList("select id from generation_tasks where id=? and user_id=? and session_id is null and deleted_at is null", task, user);
        if (ids.isEmpty()) continue;
        if (!created) {
          jdbc.update("insert into generation_sessions(id,user_id,title) values (?,?,?)", session, user, title(group.name()));
          created = true;
        }
        jdbc.update("update generation_tasks set session_id=? where id=? and user_id=? and session_id is null", session, task, user);
      }
    }
    // No reliable cache evidence: preserve each old task independently, never merge by prompt.
    for (var old : jdbc.queryForList("select id from generation_tasks where user_id=? and session_id is null and deleted_at is null", user)) {
      UUID session = UUID.randomUUID();
      jdbc.update("""
          insert into generation_sessions(id,user_id,title,created_at)
          select ?,user_id,left(prompt,40),created_at from generation_tasks where id=? and user_id=?
          """, session,old.get("id"),user);
      jdbc.update("update generation_tasks set session_id=? where id=? and user_id=? and session_id is null",session,old.get("id"),user);
    }
    return jdbc.queryForList("""
        select s.id,s.title,coalesce(max(t.created_at),s.created_at) as latest_at
        from generation_sessions s left join generation_tasks t on t.session_id=s.id
        where s.user_id=? and s.deleted_at is null group by s.id
        order by latest_at desc,s.id desc
        """, user);
  }

  @Transactional
  public void rename(UUID user, UUID id, String name) {
    if (jdbc.update("update generation_sessions set title=? where id=? and user_id=? and deleted_at is null", title(name), id, user) != 1) notFound();
  }

  @Transactional
  public void delete(UUID user, UUID id) {
    jdbc.queryForList("select user_id from credit_accounts where user_id=? for update", user);
    if(jdbc.queryForList("select id from generation_sessions where id=? and user_id=? for update",id,user).isEmpty()) notFound();
    var ids=jdbc.query("select id from generation_tasks where session_id=? and user_id=? order by id for update",(rs,row)->rs.getObject(1,UUID.class),id,user);
    jdbc.update("update generation_sessions set deleted_at=coalesce(deleted_at,now()) where id=?",id);
    jdbc.update("update generation_tasks set deleted_at=coalesce(deleted_at,now()) where session_id=? and user_id=?",id,user);
    if(lifecycle!=null) ids.forEach(lifecycle::requestTask);
  }
  private static String title(String value) { return value == null || value.isBlank() ? "创作会话" : value.trim().substring(0, Math.min(value.trim().length(), 80)); }
  private static void notFound() { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在"); }
  public record LegacySession(String name, List<UUID> taskIds) {}
}
