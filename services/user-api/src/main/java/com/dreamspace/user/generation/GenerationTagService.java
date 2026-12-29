package com.dreamspace.user.generation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class GenerationTagService {
  public static final int MAX_TAGS = 5;
  private final JdbcTemplate jdbc;

  public GenerationTagService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public List<TagView> suggest(String query, int requestedLimit) {
    int limit = Math.max(1, Math.min(requestedLimit, 20));
    String term = query == null ? "" : query.trim();
    if (term.length() > 64) term = term.substring(0, 64);
    String pattern = "%" + escapeLike(term) + "%";
    return jdbc.query("""
        select distinct t.id,t.slug,t.name
        from inspiration_tags t
        left join inspiration_tag_aliases a on a.tag_id=t.id
        where t.status='active' and (?='' or t.name ilike ? escape '\\' or a.alias ilike ? escape '\\')
        order by t.name,t.id
        limit ?
        """, (rs, row) -> new TagView(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("slug")),
        term, pattern, pattern, limit);
  }

  public static List<UUID> normalize(List<UUID> ids) {
    if (ids == null || ids.isEmpty()) return List.of();
    if (ids.size() > MAX_TAGS || ids.stream().anyMatch(java.util.Objects::isNull)) throw new InvalidTagSelectionException();
    var unique = new java.util.TreeSet<UUID>(java.util.Comparator.comparing(UUID::toString));
    unique.addAll(ids);
    if (unique.size() != ids.size()) throw new InvalidTagSelectionException();
    return List.copyOf(unique);
  }

  public void requireEnabled(List<UUID> ids) {
    if (ids.isEmpty()) return;
    String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
    List<UUID> found = jdbc.query("select id from inspiration_tags where status='active' and id in (" + placeholders + ") order by id",
        (rs, row) -> rs.getObject(1, UUID.class), ids.toArray());
    if (found.size() != ids.size()) throw new InvalidTagSelectionException("有标签已停用或不存在，请重新选择");
  }

  public List<UUID> forTask(UUID taskId) {
    return jdbc.query("select tag_id from generation_task_tags where task_id=? order by tag_id",
        (rs, row) -> rs.getObject(1, UUID.class), taskId);
  }

  public void attach(UUID taskId, List<UUID> ids) {
    for (int i = 0; i < ids.size(); i++) {
      jdbc.update("insert into generation_task_tags(task_id,tag_id,position) values(?,?,?)", taskId, ids.get(i), i);
    }
  }

  private String escapeLike(String value) {
    return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }

  public record TagView(UUID id, String name, String slug) {}

  public static final class InvalidTagSelectionException extends RuntimeException {
    public InvalidTagSelectionException() { super("标签选择无效，每个任务最多选择 5 个不同的有效标签"); }
    public InvalidTagSelectionException(String message) { super(message); }
  }
}
