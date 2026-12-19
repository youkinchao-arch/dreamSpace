package com.dreamspace.user.profile;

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
import org.springframework.web.server.ResponseStatusException;

/** Owner-only projections. Public profiles must use a separate visibility-filtered query. */
@Service
public class PersonalHomeService {
  private final JdbcTemplate jdbc;
  public PersonalHomeService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  public CreationsPage creations(UUID ownerId, String cursor, int limit) {
    if (limit < 1 || limit > 48) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "每页图片数量须为 1–48");
    String after = "";
    var arguments = new ArrayList<Object>();
    arguments.add(ownerId);
    if (cursor != null && !cursor.isBlank()) {
      try {
        if (cursor.length() > 180) throw new IllegalArgumentException();
        String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split(",", -1);
        if (parts.length != 2) throw new IllegalArgumentException();
        arguments.add(Timestamp.from(Instant.parse(parts[0])));
        arguments.add(UUID.fromString(parts[1]));
        after = " and (a.created_at,a.id)<(?,?)";
      } catch (RuntimeException invalid) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片分页标记无效");
      }
    }
    arguments.add(limit + 1);
    String visible = " from generation_assets a join generation_tasks t on t.id=a.task_id"
        + " where t.user_id=? and t.deleted_at is null and a.storage_deleted_at is null and a.review_status='approved'";
    List<Creation> rows = jdbc.query("""
        select a.id,a.task_id,a.asset_index,a.created_at,t.session_id,t.prompt,t.aspect_ratio,
               t.resolution,t.image_count,t.is_private,
               t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,
               (not t.is_private and exists(select 1 from inspiration_items i where i.asset_id=a.id
                  and i.publish_status='published' and i.review_status='approved')) as published
        """ + visible + after + " order by a.created_at desc,a.id desc limit ?", (rs, index) -> {
          UUID assetId = rs.getObject("id", UUID.class);
          return new Creation(assetId, rs.getObject("task_id", UUID.class), rs.getObject("session_id", UUID.class),
              rs.getInt("asset_index"), rs.getString("prompt"), rs.getString("aspect_ratio"), rs.getString("resolution"),
              rs.getInt("image_count"), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("is_private"),
              rs.getBoolean("published"), "/api/user/generation/assets/" + assetId + "/download",
              rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type"));
        }, arguments.toArray());
    boolean more = rows.size() > limit;
    List<Creation> items = List.copyOf(rows.subList(0, Math.min(rows.size(), limit)));
    String next = null;
    if (more) {
      Creation last = items.getLast();
      next = Base64.getUrlEncoder().withoutPadding().encodeToString(
          (last.createdAt() + "," + last.assetId()).getBytes(StandardCharsets.UTF_8));
    }
    Long count = jdbc.queryForObject("select count(*)" + visible, Long.class, ownerId);
    return new CreationsPage(items, next, count == null ? 0 : count);
  }

  public record Creation(UUID assetId, UUID taskId, UUID sessionId, int assetIndex, String prompt,
      String aspectRatio, String resolution, int imageCount, Instant createdAt, boolean privateContent,
      boolean published, String imageUrl,
      String quality, String outputFormat, Integer pixelWidth, Integer pixelHeight, String contentType) {}
  public record CreationsPage(List<Creation> items, String nextCursor, long total) {}
}
