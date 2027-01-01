package com.dreamspace.user.profile;

import com.dreamspace.shared.tags.ArtworkMetadata;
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
  private static final String BASE_FROM = """
       from inspiration_items i join generation_assets a on a.id=i.asset_id
       join generation_tasks t on t.id=a.task_id join users u on u.id=t.user_id
      """;
  private static final String FROM = BASE_FROM + ArtworkMetadata.PUBLIC_JOIN;
  private static final String VISIBLE = """
       where not t.is_private and a.storage_deleted_at is null
         and i.publish_status='published' and i.review_status='approved' and a.review_status='approved'
      """;
  private static final String NAME = "coalesce(u.nickname,'用户' || right(replace(u.id::text,'-',''),8))";
  private static final String AVATAR = "case when u.avatar_object_key is not null then '/api/user/authors/' || u.id || '/avatar' end";
  // The share endpoint and discovery feed expose the same public fields and publication rules.
  private static final String PUBLIC_COLUMNS = "i.id," + ArtworkMetadata.TITLE_COLUMN + "i.public_prompt,i.category,i.aspect_ratio,i.resolution,i.image_count,i.published_at,"
        + "coalesce(t.video_publication_id,t.image_publication_id) as model_id,coalesce(t.video_model_name,t.image_model_name) as model_name,"
        + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
        + PublicMedia.COLUMNS + "u.id as author_id," + NAME + " as author_nickname," + AVATAR + " as author_avatar_url,"
        + "(select count(*) from inspiration_likes x where x.inspiration_id=i.id) as like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) as favorite_count,"
        + ArtworkTags.COLUMNS;
  private static final Map<String,String> CATEGORY_NAMES = Map.of(
      "design", "设计", "portrait", "人像", "anime", "动漫",
      "photography", "摄影", "illustration", "插画");

  public PublicAuthorService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public List<Map<String,Object>> feed() {
    // Preserve the established snake_case feed contract and ordering; only add public author fields.
    return jdbc.queryForList("select i.id," + ArtworkMetadata.TITLE_COLUMN + "i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,i.published_at,"
        + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
        + PublicMedia.COLUMNS + "u.id as author_id," + NAME + " as author_nickname," + AVATAR + " as author_avatar_url,"
        + "(select count(*) from inspiration_likes x where x.inspiration_id=i.id) as like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) as favorite_count"
        + FROM + VISIBLE + " order by i.sort_order desc,i.published_at desc nulls last,i.created_at desc limit 100");
  }

  /**
   * Stable public discovery feed. The legacy array feed above remains unchanged for old clients.
   */
  public InspirationPage inspirationFeed(String category, String tag, String query, String cursor, int limit) {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页灵感数量须为 1–48");
    String categoryName = normalizeCategory(category);
    String term = searchTerm(query);
    UUID tagId = resolveTag(tag);
    var args = new ArrayList<Object>();
    StringBuilder where = new StringBuilder(VISIBLE);
    if (categoryName != null) {
      where.append(" and i.category=?");
      args.add(categoryName);
    }
    if (tag != null && !tag.isBlank() && tagId == null) return new InspirationPage(List.of(), null);
    if (tagId != null) {
      where.append("""
           and exists (select 1 from generation_task_tags filter_tt
             join inspiration_tags tag on tag.id=filter_tt.tag_id and tag.status='active'
             where filter_tt.task_id=t.id and filter_tt.tag_id=?)
          """);
      args.add(tagId);
    }
    if (!term.isBlank()) {
      String pattern = "%" + escapeLike(term) + "%";
      where.append(" and (").append(ArtworkMetadata.TITLE).append(" ilike ? escape '\\' or i.public_prompt ilike ? escape '\\' or ")
          .append(NAME).append("""
               ilike ? escape '\\' or exists (
                 select 1 from generation_task_tags search_tt
                 join inspiration_tags search_tag on search_tag.id=search_tt.tag_id and search_tag.status='active'
                 left join inspiration_tag_aliases search_alias on search_alias.tag_id=search_tag.id
                 where search_tt.task_id=t.id and (search_tag.name ilike ? escape '\\'
                   or search_tag.slug ilike ? escape '\\' or search_alias.alias ilike ? escape '\\'
                   or search_alias.normalized_alias ilike ? escape '\\'))
               or exists (select 1 from unnest(j.tags) as ai(label) where ai.label ilike ? escape '\\'))
              """);
      args.addAll(java.util.Collections.nCopies(8, pattern));
    }
    // Continue an in-flight two-field cursor using its original order, including further pages.
    boolean legacyCursor = false;
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length() > 180) throw new IllegalArgumentException();
        String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1);
        legacyCursor = parts.length == 2;
        if (legacyCursor) {
          args.add(Timestamp.from(Instant.parse(parts[0])));
          args.add(UUID.fromString(parts[1]));
          where.append(" and (coalesce(i.published_at,i.created_at),i.id)<(?,?)");
        } else {
          if (parts.length != 4) throw new IllegalArgumentException();
          args.add(Integer.parseInt(parts[0]));
          args.add(parts[1].isEmpty() ? null : Timestamp.from(Instant.parse(parts[1])));
          args.add(Timestamp.from(Instant.parse(parts[2])));
          args.add(UUID.fromString(parts[3]));
          where.append("""
               and (i.sort_order,coalesce(i.published_at,'-infinity'::timestamptz),i.created_at,i.id)
                 < (?,coalesce(?::timestamptz,'-infinity'::timestamptz),?,?)
              """);
        }
      } catch (RuntimeException invalid) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感分页标记无效");
      }
    }
    args.add(limit + 1);
    String sql = "select " + PUBLIC_COLUMNS + ",i.sort_order,i.created_at " + FROM + where
        + (legacyCursor ? " order by coalesce(i.published_at,i.created_at) desc,i.id desc"
            : " order by i.sort_order desc,i.published_at desc nulls last,i.created_at desc,i.id desc")
        + " limit ?";
    var rows = jdbc.queryForList(sql, args.toArray());
    boolean more = rows.size() > limit;
    List<Map<String,Object>> items = new ArrayList<>();
    for (Map<String,Object> row : rows.subList(0, Math.min(limit, rows.size()))) items.add(publicFeedItem(row));
    String next = null;
    if (more) {
      Map<String,Object> last = rows.get(limit - 1);
      Timestamp published = (Timestamp) last.get("published_at");
      Instant created = ((Timestamp) last.get("created_at")).toInstant();
      String key = legacyCursor ? (published == null ? created : published.toInstant()) + "," + last.get("id")
          : last.get("sort_order") + "," + (published == null ? "" : published.toInstant()) + "," + created + "," + last.get("id");
      next = Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(StandardCharsets.UTF_8));
    }
    return new InspirationPage(List.copyOf(items), next);
  }

  public Map<String,Object> inspirationDetail(UUID id, java.util.function.Predicate<String> exists) {
    var rows = jdbc.queryForList("select " + PUBLIC_COLUMNS + ",a.object_key,a.cover_key " + FROM + VISIBLE + " and i.id=?", id);
    if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    var row = rows.getFirst();
    var key = (String) row.remove("object_key");
    var cover = (String) row.remove("cover_key");
    if (key == null || !exists.test(key) || "video".equals(row.get("media_type")) && (cover==null || !exists.test(cover))) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    return publicFeedItem(row);
  }

  public List<Map<String,Object>> inspirationTagSuggestions(String category, String query, int requestedLimit) {
    int limit = Math.max(1, Math.min(requestedLimit, 20));
    String categoryName = normalizeCategory(category);
    String term = searchTerm(query);
    String pattern = "%" + escapeLike(term) + "%";
    var args = new ArrayList<Object>(java.util.Collections.nCopies(4, pattern));
    String scope = categoryName == null ? "" : " and i.category=?";
    if (categoryName != null) args.addAll(List.of(categoryName,categoryName));
    args.add(pattern);
    args.add(term);
    args.add(limit);
    // A duplicate display name keeps the real system filter. Limit after de-duplication,
    // and put an exact match ahead of substring matches even in a long suggestion list.
    String sql = """
        with candidates as (
          select tag.id,tag.slug,tag.name from inspiration_tags tag
          where tag.status='active' and (tag.name ilike ? escape '\\' or tag.slug ilike ? escape '\\'
            or exists (select 1 from inspiration_tag_aliases al where al.tag_id=tag.id
              and (al.alias ilike ? escape '\\' or al.normalized_alias ilike ? escape '\\')))
            and exists (select 1 %s join generation_task_tags tt on tt.task_id=t.id and tt.tag_id=tag.id %s)
          union all
          select null,null,ai.label %s
          cross join lateral unnest(j.tags) as ai(label)
          %s and ai.label ilike ? escape '\\'
        ), unique_tags as (
          select distinct on (lower(name)) id,slug,name from candidates
          order by lower(name),id nulls last,name
        )
        select id,slug,name from unique_tags
        order by (lower(name)=lower(?)) desc,id is null,name,id limit ?
        """.formatted(BASE_FROM, VISIBLE + scope, FROM, VISIBLE + scope);
    return jdbc.query(sql, (rs,n) -> {
      UUID id = rs.getObject("id",UUID.class);
      String name = rs.getString("name");
      if (id == null) return Map.<String,Object>of("source","ai","name",name);
      return Map.<String,Object>of("id",id,"slug",rs.getString("slug"),"name",name);
    }, args.toArray());
  }

  private String searchTerm(String query) {
    String term = query == null ? "" : query.strip();
    if (term.length() > 120) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "搜索内容过长");
    return term.startsWith("#") || term.startsWith("＃") ? term.substring(1).stripLeading() : term;
  }

  private Map<String,Object> publicFeedItem(Map<String,Object> row) {
    var item = new LinkedHashMap<String,Object>(row);
    item.remove("sort_order");
    item.remove("created_at");
    item.put("tags", ArtworkTags.manual((String)item.remove("tags_json")));
    item.put("ai_tags", ArtworkTags.analyzed((String)item.remove("ai_tags_json")));
    return item;
  }

  private String normalizeCategory(String category) {
    if (category == null || category.isBlank()) return null;
    String value = category.trim().toLowerCase(java.util.Locale.ROOT);
    if (value.equals("all") || value.equals("recommended") || value.equals("推荐")) return null;
    String mapped = CATEGORY_NAMES.get(value);
    if (mapped != null) return mapped;
    if (CATEGORY_NAMES.containsValue(category.trim())) return category.trim();
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感分类无效");
  }

  private UUID resolveTag(String tag) {
    if (tag == null || tag.isBlank()) return null;
    String value = tag.trim();
    try {
      return UUID.fromString(value);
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
        select i.id,i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,
               coalesce(t.video_publication_id,t.image_publication_id) as image_publication_id,coalesce(t.video_model_name,t.image_model_name) as image_model_name,
               t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,
               i.category,
               coalesce(i.published_at,i.created_at) as published_at,
        """ + com.dreamspace.user.profile.PublicMedia.COLUMNS + """
        """ + ArtworkMetadata.TITLE_COLUMN + ArtworkTags.COLUMNS + FROM + VISIBLE + " and u.id=?" + after + " order by coalesce(i.published_at,i.created_at) desc,i.id desc limit ?",
        (rs,n) -> new Work(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("public_prompt"),
            rs.getString("aspect_ratio"),rs.getString("resolution"),(Integer)rs.getObject("image_count"),rs.getTimestamp("published_at").toInstant(),rs.getString("image_url"),
            rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type"),
            rs.getString("category"), ArtworkTags.manual(rs.getString("tags_json")), ArtworkTags.analyzed(rs.getString("ai_tags_json")),
            rs.getObject("image_publication_id",UUID.class),rs.getString("image_model_name"),rs.getString("media_type"),rs.getString("video_url"),
            rs.getObject("duration_seconds",Integer.class),rs.getString("video_mode")),args.toArray());
    boolean more=rows.size()>limit; List<Work> items=List.copyOf(rows.subList(0,Math.min(limit,rows.size()))); String next=null;
    if (more) { var last=items.getLast(); next=Base64.getUrlEncoder().withoutPadding().encodeToString((last.publishedAt()+","+last.id()).getBytes(StandardCharsets.UTF_8)); }
    return new WorksPage(items,next,count(id));
  }

  private long count(UUID id) {
    Long count=jdbc.queryForObject("select count(*)"+BASE_FROM+VISIBLE+" and u.id=?",Long.class,id); return count==null?0:count;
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
                     List<Map<String,Object>> tags, List<String> aiTags, UUID modelId, String modelName,
                     String mediaType, String videoUrl, Integer durationSeconds, String videoMode) {}
  public record WorksPage(List<Work> items,String nextCursor,long total) {}
  public record InspirationPage(List<Map<String,Object>> items, String nextCursor) {}
}
