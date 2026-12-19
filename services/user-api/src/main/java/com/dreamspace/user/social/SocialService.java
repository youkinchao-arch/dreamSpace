package com.dreamspace.user.social;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SocialService {
  private final JdbcTemplate jdbc;
  private static final String VISIBLE = "i.publish_status='published' and i.review_status='approved' and a.review_status='approved' and not t.is_private and a.storage_deleted_at is null";
  public SocialService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @Transactional
  public Status like(UUID userId, UUID inspirationId, boolean enabled) { return toggle(userId, inspirationId, enabled, "inspiration_likes"); }
  @Transactional
  public Status favorite(UUID userId, UUID inspirationId, boolean enabled) { return toggle(userId, inspirationId, enabled, "inspiration_favorites"); }

  private Status toggle(UUID userId, UUID inspirationId, boolean enabled, String table) {
    ensureVisible(inspirationId);
    if (enabled) jdbc.update("insert into " + table + "(user_id,inspiration_id) values(?,?) on conflict (user_id,inspiration_id) do nothing", userId, inspirationId);
    else jdbc.update("delete from " + table + " where user_id=? and inspiration_id=?", userId, inspirationId);
    return status(userId, inspirationId);
  }

  public Status status(UUID userId, UUID inspirationId) {
    ensureVisible(inspirationId);
    return statusUnchecked(userId, inspirationId);
  }

  private Status statusUnchecked(UUID userId, UUID inspirationId) {
    long likes = count("inspiration_likes", inspirationId), favorites = count("inspiration_favorites", inspirationId);
    boolean liked = exists("select exists(select 1 from inspiration_likes where user_id=? and inspiration_id=?)", userId, inspirationId);
    boolean favorited = exists("select exists(select 1 from inspiration_favorites where user_id=? and inspiration_id=?)", userId, inspirationId);
    return new Status(inspirationId, likes, favorites, liked, favorited);
  }

  @Transactional
  public FollowStatus follow(UUID followerId, UUID authorId, boolean enabled) {
    if (!exists("select exists(select 1 from users where id=?)", authorId)) throw notFound("作者不存在");
    if (followerId.equals(authorId)) throw new ResponseStatusException(HttpStatus.CONFLICT, "不能关注自己");
    if (enabled) jdbc.update("insert into author_follows(follower_id,author_id) values(?,?) on conflict (follower_id,author_id) do nothing", followerId, authorId);
    else jdbc.update("delete from author_follows where follower_id=? and author_id=?", followerId, authorId);
    return followStatusUnchecked(followerId, authorId);
  }

  public FollowStatus followStatus(UUID followerId, UUID authorId) {
    if (!exists("select exists(select 1 from users where id=?)", authorId)) throw notFound("作者不存在");
    return followStatusUnchecked(followerId, authorId);
  }

  private FollowStatus followStatusUnchecked(UUID followerId, UUID authorId) {
    return new FollowStatus(authorId, count("author_follows", "author_id", authorId),
        count("author_follows", "follower_id", authorId), exists("select exists(select 1 from author_follows where follower_id=? and author_id=?)", followerId, authorId));
  }

  public SavedPage saved(UUID userId, String kind, String cursor, int limit) {
    if (!List.of("liked", "favorites").contains(kind)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "保存列表类型无效");
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页数量须为 1–48");
    String table = "liked".equals(kind) ? "inspiration_likes" : "inspiration_favorites";
    var args = new ArrayList<Object>(); args.add(userId); String after = "";
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length() > 180) throw new IllegalArgumentException();
        String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1);
        if (parts.length != 2) throw new IllegalArgumentException();
        args.add(Timestamp.from(Instant.parse(parts[0]))); args.add(UUID.fromString(parts[1]));
        after = " and (r.created_at,r.inspiration_id)<(?,?)";
      } catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "列表分页标记无效"); }
    }
    args.add(limit + 1);
    var rows = jdbc.query("select i.id,i.title,i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,"
      + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
      + "coalesce(i.published_at,i.created_at) published_at,'/api/user/inspirations/' || i.asset_id || '/image' image_url,"
      + "u.id author_id,coalesce(u.nickname,'用户' || right(replace(u.id::text,'-',''),8)) author_nickname,"
      + "case when u.avatar_object_key is not null then '/api/user/authors/' || u.id || '/avatar' end author_avatar_url,"
      + "(select count(*) from inspiration_likes x where x.inspiration_id=i.id) like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) favorite_count "
      + "from " + table + " r join inspiration_items i on i.id=r.inspiration_id join generation_assets a on a.id=i.asset_id"
      + " join generation_tasks t on t.id=a.task_id join users u on u.id=t.user_id"
      + " where r.user_id=? and " + VISIBLE + after + " order by r.created_at desc,r.inspiration_id desc limit ?",
      (rs,n) -> new SavedWork(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("public_prompt"),
        rs.getString("aspect_ratio"),rs.getString("resolution"),(Integer)rs.getObject("image_count"),rs.getTimestamp("published_at").toInstant(),
        rs.getString("image_url"),rs.getObject("author_id",UUID.class),rs.getString("author_nickname"),rs.getString("author_avatar_url"),
        rs.getLong("like_count"),rs.getLong("favorite_count"),"liked".equals(kind),"favorites".equals(kind),
        rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type")), args.toArray());
    boolean more = rows.size() > limit; List<SavedWork> items = List.copyOf(rows.subList(0, Math.min(limit, rows.size()))); String next = null;
    if (more) { var last = items.getLast(); next = Base64.getUrlEncoder().withoutPadding().encodeToString((last.publishedAt() + "," + last.id()).getBytes(StandardCharsets.UTF_8)); }
    return new SavedPage(items, next);
  }

  public SavedPage published(UUID userId, String cursor, int limit) {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页数量须为 1–48");
    var args = new ArrayList<Object>(); args.add(userId); args.add(userId); args.add(userId); String after = "";
    if (cursor != null && !cursor.isBlank()) {
      try { if (cursor.length() > 180) throw new IllegalArgumentException(); String[] p = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1); if (p.length != 2) throw new IllegalArgumentException(); args.add(Timestamp.from(Instant.parse(p[0]))); args.add(UUID.fromString(p[1])); after = " and (coalesce(i.published_at,i.created_at),i.id)<(?,?)"; }
      catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "列表分页标记无效"); }
    }
    args.add(limit + 1);
    var rows = jdbc.query("select i.id,i.title,i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,"
      + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
      + "coalesce(i.published_at,i.created_at) published_at,'/api/user/inspirations/'||i.asset_id||'/image' image_url,u.id author_id,coalesce(u.nickname,'用户'||right(replace(u.id::text,'-',''),8)) author_nickname,case when u.avatar_object_key is not null then '/api/user/authors/'||u.id||'/avatar' end author_avatar_url,(select count(*) from inspiration_likes x where x.inspiration_id=i.id) like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) favorite_count,exists(select 1 from inspiration_likes x where x.user_id=? and x.inspiration_id=i.id) liked,exists(select 1 from inspiration_favorites x where x.user_id=? and x.inspiration_id=i.id) favorited from inspiration_items i join generation_assets a on a.id=i.asset_id join generation_tasks t on t.id=a.task_id join users u on u.id=t.user_id where t.user_id=? and " + VISIBLE + after + " order by coalesce(i.published_at,i.created_at) desc,i.id desc limit ?",
      (rs,n) -> new SavedWork(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("public_prompt"),rs.getString("aspect_ratio"),rs.getString("resolution"),(Integer)rs.getObject("image_count"),rs.getTimestamp("published_at").toInstant(),rs.getString("image_url"),rs.getObject("author_id",UUID.class),rs.getString("author_nickname"),rs.getString("author_avatar_url"),rs.getLong("like_count"),rs.getLong("favorite_count"),rs.getBoolean("liked"),rs.getBoolean("favorited"),
        rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type")), args.toArray());
    boolean more=rows.size()>limit; List<SavedWork> items=List.copyOf(rows.subList(0,Math.min(limit,rows.size()))); String next=null; if(more){var last=items.getLast();next=Base64.getUrlEncoder().withoutPadding().encodeToString((last.publishedAt()+","+last.id()).getBytes(StandardCharsets.UTF_8));} return new SavedPage(items,next);
  }

  public FollowPage following(UUID followerId, String cursor, int limit) {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页数量须为 1–48");
    var args = new ArrayList<Object>(); args.add(followerId); String after = "";
    if (cursor != null && !cursor.isBlank()) {
      try { if (cursor.length() > 180) throw new IllegalArgumentException(); String[] p = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1); if (p.length != 2) throw new IllegalArgumentException(); args.add(Timestamp.from(Instant.parse(p[0]))); args.add(UUID.fromString(p[1])); after = " and (f.created_at,f.author_id)<(?,?)"; }
      catch (RuntimeException invalid) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "关注分页标记无效"); }
    }
    args.add(limit + 1);
    var rows = jdbc.query("select u.id,coalesce(u.nickname,'用户'||right(replace(u.id::text,'-',''),8)) nickname,u.biography,case when u.avatar_object_key is not null then '/api/user/authors/'||u.id||'/avatar' end avatar_url,f.created_at from author_follows f join users u on u.id=f.author_id where f.follower_id=?" + after + " order by f.created_at desc,f.author_id desc limit ?",
      (rs,n) -> new FollowedAuthor(rs.getObject("id",UUID.class),rs.getString("nickname"),rs.getString("biography"),rs.getString("avatar_url"),rs.getTimestamp("created_at").toInstant()), args.toArray());
    boolean more = rows.size() > limit; List<FollowedAuthor> items = List.copyOf(rows.subList(0, Math.min(limit, rows.size()))); String next = null;
    if (more) { var last = items.getLast(); next = Base64.getUrlEncoder().withoutPadding().encodeToString((last.followedAt() + "," + last.id()).getBytes(StandardCharsets.UTF_8)); }
    return new FollowPage(items, next);
  }

  private void ensureVisible(UUID id) {
    if (!exists("select exists(select 1 from inspiration_items i join generation_assets a on a.id=i.asset_id join generation_tasks t on t.id=a.task_id where i.id=? and " + VISIBLE + ")", id)) throw notFound("灵感暂不可用");
  }
  private long count(String table, UUID id) { return count(table, "inspiration_id", id); }
  private long count(String table, String column, UUID id) { Long n = jdbc.queryForObject("select count(*) from " + table + " where " + column + "=?", Long.class, id); return n == null ? 0 : n; }
  private boolean exists(String sql, Object... args) { return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args)); }
  private ResponseStatusException notFound(String message) { return new ResponseStatusException(HttpStatus.NOT_FOUND, message); }

  public record Status(UUID inspirationId,long likeCount,long favoriteCount,boolean liked,boolean favorited) {}
  public record FollowStatus(UUID authorId,long followerCount,long followingCount,boolean following) {}
  public record SavedWork(UUID id,String title,String publicPrompt,String aspectRatio,String resolution,Integer imageCount,Instant publishedAt,String imageUrl,UUID authorId,String authorNickname,String authorAvatarUrl,long likeCount,long favoriteCount,boolean liked,boolean favorited,
      String quality, String outputFormat, Integer pixelWidth, Integer pixelHeight, String contentType) {}
  public record SavedPage(List<SavedWork> items,String nextCursor) {}
  public record FollowedAuthor(UUID id,String nickname,String biography,String avatarUrl,Instant followedAt) {}
  public record FollowPage(List<FollowedAuthor> items,String nextCursor) {}
}
