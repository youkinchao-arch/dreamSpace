package com.dreamspace.user.profile;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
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
  public PublicAuthorService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public List<Map<String,Object>> feed() {
    // Preserve the established snake_case feed contract and ordering; only add public author fields.
    return jdbc.queryForList("select i.id,i.title,i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,i.published_at,"
        + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,"
        + "'/api/user/inspirations/' || i.asset_id || '/image' as image_url,u.id as author_id," + NAME + " as author_nickname," + AVATAR + " as author_avatar_url,"
        + "(select count(*) from inspiration_likes x where x.inspiration_id=i.id) as like_count,(select count(*) from inspiration_favorites x where x.inspiration_id=i.id) as favorite_count"
        + FROM + VISIBLE + " order by i.sort_order desc,i.published_at desc nulls last,i.created_at desc limit 100");
  }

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
               coalesce(i.published_at,i.created_at) as published_at,
               '/api/user/inspirations/' || i.asset_id || '/image' as image_url
        """ + FROM + VISIBLE + " and u.id=?" + after + " order by coalesce(i.published_at,i.created_at) desc,i.id desc limit ?",
        (rs,n) -> new Work(rs.getObject("id",UUID.class),rs.getString("title"),rs.getString("public_prompt"),
            rs.getString("aspect_ratio"),rs.getString("resolution"),(Integer)rs.getObject("image_count"),rs.getTimestamp("published_at").toInstant(),rs.getString("image_url"),
            rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type")),args.toArray());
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
                     String quality, String outputFormat, Integer pixelWidth, Integer pixelHeight, String contentType) {}
  public record WorksPage(List<Work> items,String nextCursor,long total) {}
}
