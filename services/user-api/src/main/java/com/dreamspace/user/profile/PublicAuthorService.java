package com.dreamspace.user.profile;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Public projections are deliberately independent of the owner-only account and task APIs. */
@Service
public class PublicAuthorService {
  private final JdbcTemplate jdbc;
  private static final String FROM = """
       from inspiration_items i join generation_assets a on a.id=i.asset_id
       join generation_tasks t on t.id=a.task_id join users u on u.id=t.user_id
      """;
  private static final String VISIBLE = """
       where not t.is_private and a.storage_deleted_at is null
         and i.publish_status='published' and i.review_status='approved' and a.review_status='approved'
      """;
  private static final String NAME = "coalesce(u.nickname,'用户' || right(replace(u.id::text,'-',''),8))";
  private static final String AVATAR = "case when u.avatar_object_key is not null then '/api/user/authors/' || u.id || '/avatar' end";
  private final ObjectMapper json;
  private static final TypeReference<List<Map<String,Object>>> TAG_LIST = new TypeReference<>() {};
  private static final Map<String,String> CATEGORY_NAMES = Map.of(
      "recommended", "推荐", "design", "设计", "portrait", "人像", "anime", "动漫",
      "photography", "摄影", "illustration", "插画");

  public PublicAuthorService(JdbcTemplate jdbc) { this(jdbc, new ObjectMapper()); }
  @org.springframework.beans.factory.annotation.Autowired
  public PublicAuthorService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

  public List<Map<String,Object>> feed() {
    // Preserve the established snake_case feed contract and ordering; only add public author fields.
    return jdbc.queryForList("select i.id,i.title,i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,i.published_at,"
        + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
        + "'/api/user/inspirations/' || i.asset_id || '/image' as image_url,u.id as author_id," + NAME + " as author_nickname," + AVATAR + " as author_avatar_url,"
        + "(select count(*) from inspiration_likes x where x.inspiration_id=i.id) as like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) as favorite_count"
        + FROM + VISIBLE + " order by i.sort_order desc,i.published_at desc nulls last,i.created_at desc limit 100");
  }

  /**
   * Stable public discovery feed. The legacy array feed above remains unchanged for old clients.
   */
  public InspirationPage inspirationFeed(String category, String tag, String query, String cursor, int limit) {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页灵感数量须为 1–48");
    String categoryName = normalizeCategory(category);
    String term = query == null ? "" : query.trim();
    if (term.length() > 120) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "搜索内容过长");
    UUID tagId = resolveTag(tag);
    var args = new ArrayList<Object>();
    StringBuilder where = new StringBuilder(VISIBLE);
    if (categoryName != null) {
      where.append(" and i.category=?");
      args.add(categoryName);
    }
    if (tag != null && !tag.isBlank() && tagId == null) return new InspirationPage(List.of(), null);
    if (tagId != null) {
      where.append(" and exists (select 1 from generation_task_tags filter_tt where filter_tt.task_id=t.id and filter_tt.tag_id=?)");
      args.add(tagId);
    }
    if (!term.isBlank()) {
      String pattern = "%" + escapeLike(term) + "%";
      where.append(" and (i.title ilike ? escape '\\' or i.public_prompt ilike ? escape '\\' or ")
          .append(NAME).append(" ilike ? escape '\\' or exists (select 1 from generation_task_tags search_tt join inspiration_tags search_tag on search_tag.id=search_tt.tag_id left join inspiration_tag_aliases search_alias on search_alias.tag_id=search_tag.id where search_tt.task_id=t.id and (search_tag.name ilike ? escape '\\' or search_tag.slug ilike ? escape '\\' or search_alias.alias ilike ? escape '\\' or search_alias.normalized_alias ilike ? escape '\\')))");
      args.add(pattern); args.add(pattern); args.add(pattern); args.add(pattern); args.add(pattern); args.add(pattern); args.add(pattern);
    }
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length() > 180) throw new IllegalArgumentException();
        String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1);
        if (parts.length != 2) throw new IllegalArgumentException();
        args.add(Timestamp.from(Instant.parse(parts[0])));
        args.add(UUID.fromString(parts[1]));
        where.append(" and (coalesce(i.published_at,i.created_at),i.id)<(?,?)");
      } catch (RuntimeException invalid) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感分页标记无效");
      }
    }
    args.add(limit + 1);
    String sql = "select i.id,i.title,i.public_prompt,i.category,i.aspect_ratio,i.resolution,i.image_count,i.published_at,"
        + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
        + "'/api/user/inspirations/' || i.asset_id || '/image' as image_url,u.id as author_id," + NAME + " as author_nickname," + AVATAR + " as author_avatar_url,"
        + "(select count(*) from inspiration_likes x where x.inspiration_id=i.id) as like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) as favorite_count,"
        + "coalesce((select jsonb_agg(jsonb_build_object('id',tag.id,'slug',tag.slug,'name',tag.name) order by task_tag.position,tag.name) "
        + "from generation_task_tags task_tag join inspiration_tags tag on tag.id=task_tag.tag_id and tag.status='active' where task_tag.task_id=t.id),'[]'::jsonb)::text as tags_json,"
        + "coalesce(i.published_at,i.created_at) as feed_time " + FROM + where
        + " order by coalesce(i.published_at,i.created_at) desc,i.id desc limit ?";
    var rows = jdbc.queryForList(sql, args.toArray());
    boolean more = rows.size() > limit;
    List<Map<String,Object>> items = new ArrayList<>();
    for (Map<String,Object> row : rows.subList(0, Math.min(limit, rows.size()))) items.add(publicFeedItem(row));
    String next = null;
    if (more) {
      Map<String,Object> last = rows.get(limit - 1);
      Instant time = ((Timestamp) last.get("feed_time")).toInstant();
      next = Base64.getUrlEncoder().withoutPadding().encodeToString((time + "," + last.get("id")).getBytes(StandardCharsets.UTF_8));
    }
    return new InspirationPage(List.copyOf(items), next);
  }

  public List<Map<String,Object>> inspirationTagSuggestions(String query, int requestedLimit) {
    int limit = Math.max(1, Math.min(requestedLimit, 20));
    String term = query == null ? "" : query.trim();
    if (term.length() > 64) term = term.substring(0, 64);
    String pattern = "%" + escapeLike(term) + "%";
    return jdbc.queryForList("""
        select distinct t.id,t.slug,t.name
        from inspiration_tags t left join inspiration_tag_aliases a on a.tag_id=t.id
        where t.status='active' and (?='' or t.name ilike ? escape '\\' or t.slug ilike ? escape '\\' or a.alias ilike ? escape '\\' or a.normalized_alias ilike ? escape '\\')
        order by t.name,t.id limit ?
        """, term, pattern, pattern, pattern, pattern, limit);
  }

  private Map<String,Object> publicFeedItem(Map<String,Object> row) {
    var item = new LinkedHashMap<String,Object>(row);
    item.remove("feed_time");
    Object raw = item.remove("tags_json");
    try { item.put("tags", raw == null ? List.of() : json.readValue(String.valueOf(raw), TAG_LIST)); }
    catch (Exception ignored) { item.put("tags", List.of()); }
    return item;
  }

  private List<Map<String,Object>> parseTags(String raw) {
    try { return raw == null ? List.of() : json.readValue(raw, TAG_LIST); }
    catch (Exception ignored) { return List.of(); }
  }

  private String normalizeCategory(String category) {
    if (category == null || category.isBlank() || "all".equalsIgnoreCase(category)) return null;
    String value = category.trim().toLowerCase(java.util.Locale.ROOT);
    String mapped = CATEGORY_NAMES.get(value);
    if (mapped != null) return mapped;
    if (CATEGORY_NAMES.containsValue(category.trim())) return category.trim();
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感分类无效");
  }

  private UUID resolveTag(String tag) {
    if (tag == null || tag.isBlank()) return null;
    String value = tag.trim();
    try {
      UUID id = UUID.fromString(value);
      return jdbc.query("select id from inspiration_tags where id=? and status='active'", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, id);
    } catch (IllegalArgumentException ignored) {
      return jdbc.query("""
          select distinct t.id from inspiration_tags t left join inspiration_tag_aliases a on a.tag_id=t.id
          where t.status='active' and (t.slug=? or t.name=? or a.alias=? or a.normalized_alias=lower(?)) limit 1
          """, rs -> rs.next() ? rs.getObject(1, UUID.class) : null, value, value, value, value);
    }
  }

  private String escapeLike(String value) { return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"); }

  public Author profile(UUID id) {
    var rows = jdbc.query("select u.id," + NAME + " as nickname,u.biography," + AVATAR + " as avatar_url"
        + ", (select count(*) from author_follows f where f.author_id=u.id) as follower_count"
        + ", (select count(*) from author_follows f where f.follower_id=u.id) as following_count"
        + " from users u where u.id=?", (rs,n) -> new Author(rs.getObject("id",UUID.class),
            rs.getString("nickname"),rs.getString("biography"),rs.getString("avatar_url"),count(id),rs.getLong("follower_count"),rs.getLong("following_count")),id);
    if (rows.isEmpty()) throw missing();
    return rows.getFirst();
  }

  public WorksPage works(UUID id, String cursor, int limit) {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"每页作品数量须为 1–48");
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from users where id=?)",Boolean.class,id))) throw missing();
    var args = new ArrayList<Object>(); args.add(id); String after="";
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length()>180) throw new IllegalArgumentException();
        String[] parts=new String(Base64.getUrlDecoder().decode(cursor),StandardCharsets.UTF_8).split(",",-1);
        if (parts.length!=2) throw new IllegalArgumentException();
        args.add(Timestamp.from(Instant.parse(parts[0]))); args.add(UUID.fromString(parts[1]));
        after=" and (coalesce(i.published_at,i.created_at),i.id)<(?,?)";
      } catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"作品分页标记无效"); }
    }
    args.add(limit+1);
    var rows=jdbc.query("""
        select i.id,i.title,i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,
               t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,
               i.category,
               coalesce((select jsonb_agg(jsonb_build_object('id',tag.id,'slug',tag.slug,'name',tag.name) order by task_tag.position,tag.name)
                 from generation_task_tags task_tag join inspiration_tags tag on tag.id=task_tag.tag_id and tag.status='active' where task_tag.task_id=t.id),'[]'::jsonb)::text as tags_json,
               coalesce(i.published_at,i.created_at) as published_at,
               '/api/user/inspirations/' || i.asset_id || '/image' as image_url
        """ + FROM + VISIBLE + " and u.id=?" + after + " order by coalesce(i.published_at,i.created_at) desc,i.id desc limit ?",
        (rs,n) -> new Work(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("public_prompt"),
            rs.getString("aspect_ratio"),rs.getString("resolution"),(Integer)rs.getObject("image_count"),rs.getTimestamp("published_at").toInstant(),rs.getString("image_url"),
            rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type"),
            rs.getString("category"), parseTags(rs.getString("tags_json"))),args.toArray());
    boolean more=rows.size()>limit; List<Work> items=List.copyOf(rows.subList(0,Math.min(limit,rows.size()))); String next=null;
    if (more) { var last=items.getLast(); next=Base64.getUrlEncoder().withoutPadding().encodeToString((last.publishedAt()+","+last.id()).getBytes(StandardCharsets.UTF_8)); }
    return new WorksPage(items,next,count(id));
  }

  private long count(UUID id) {
    Long count=jdbc.queryForObject("select count(*)"+FROM+VISIBLE+" and u.id=?",Long.class,id); return count==null?0:count;
  }
  public String avatarKey(UUID id) {
    var rows=jdbc.queryForList("select avatar_object_key from users where id=?",id);
    if (rows.isEmpty() || rows.getFirst().get("avatar_object_key")==null) throw missing();
    return String.valueOf(rows.getFirst().get("avatar_object_key"));
  }
  private ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"作者或头像暂不可用"); }
  public record Author(UUID id,String nickname,String biography,String avatarUrl,long publishedCount,long followerCount,long followingCount) {}
  public record Work(UUID id,String title,String publicPrompt,String aspectRatio,String resolution,Integer imageCount,Instant publishedAt,String imageUrl,
                     String quality, String outputFormat, Integer pixelWidth, Integer pixelHeight, String contentType, String category,
                     List<Map<String,Object>> tags) {}
  public record WorksPage(List<Work> items,String nextCursor,long total) {}
  public record InspirationPage(List<Map<String,Object>> items, String nextCursor) {}
}
