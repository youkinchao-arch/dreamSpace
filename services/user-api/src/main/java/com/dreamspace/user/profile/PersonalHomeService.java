package com.dreamspace.user.profile;

import com.dreamspace.shared.tags.ArtworkMetadata;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Owner-only projections. Public profiles must use a separate visibility-filtered query. */
@Service
public class PersonalHomeService {
  private final JdbcTemplate jdbc;
  public PersonalHomeService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public CreationsPage creations(UUID ownerId, GalleryQuery query) {
    var filters = new ArrayList<Object>();
    filters.add(ownerId);
    String visible = " from generation_assets a join generation_tasks t on t.id=a.task_id"
        + " left join inspiration_items i on i.asset_id=a.id" + ArtworkMetadata.OWNER_JOIN
        + " where t.user_id=? and t.deleted_at is null and a.storage_deleted_at is null and a.review_status='approved'"
        + query.dateFilter("a.created_at", filters);
    var arguments = new ArrayList<>(filters);
    String page = query.page("a.created_at", "a.id", arguments);
    List<Creation> rows = jdbc.query("""
        select a.id,a.task_id,a.asset_index,a.created_at,t.session_id,t.prompt,t.aspect_ratio,
               t.resolution,t.image_count,t.is_private,
               coalesce(t.video_publication_id,t.image_publication_id) model_id,coalesce(t.video_model_name,t.image_model_name) model_name,
               a.media_type,a.byte_size,t.duration_seconds,case when t.video_parameters->'materials' is not null then 'materials' else t.video_parameters->>'mode' end as video_mode,
               case when t.status in ('succeeded','partially_succeeded') then t.charged_points end as task_charge,
               t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,a.pixel_width,a.pixel_height,a.content_type,
               (not t.is_private and i.publish_status='published' and i.review_status='approved') as published,
        """ + ArtworkMetadata.TITLE_COLUMN + ArtworkTags.COLUMNS + visible + page, (rs, index) -> {
          UUID assetId = rs.getObject("id", UUID.class);
          return new Creation(assetId, rs.getObject("task_id", UUID.class), rs.getObject("session_id", UUID.class),
              rs.getInt("asset_index"), rs.getString("title"), rs.getString("prompt"), rs.getString("aspect_ratio"), rs.getString("resolution"),
              rs.getInt("image_count"), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("is_private"),
              rs.getBoolean("published"), "/api/user/generation/assets/" + assetId +
                  ("video".equals(rs.getString("media_type"))?"/cover":"/download"),
              rs.getString("quality"), rs.getString("output_format"), rs.getObject("pixel_width", Integer.class), rs.getObject("pixel_height", Integer.class), rs.getString("content_type"),
              ArtworkTags.manual(rs.getString("tags_json")), ArtworkTags.analyzed(rs.getString("ai_tags_json")),
              rs.getObject("model_id", UUID.class),rs.getString("model_name"),rs.getObject("task_charge",Long.class),
              rs.getString("media_type"),rs.getObject("duration_seconds",Integer.class),rs.getString("video_mode"),rs.getObject("byte_size",Long.class));
        }, arguments.toArray());
    List<Creation> items = List.copyOf(rows.subList(0, Math.min(rows.size(), query.limit())));
    String next = rows.size() > query.limit()
        ? GalleryQuery.cursorFor(items.getLast().createdAt(), items.getLast().assetId()) : null;
    long count = jdbc.queryForObject("select count(*)" + visible, Long.class, filters.toArray());
    return new CreationsPage(items, next, count, query.from() != null || query.to() != null);
  }

  public record Creation(UUID assetId, UUID taskId, UUID sessionId, int assetIndex, String title, String prompt,
      String aspectRatio, String resolution, int imageCount, Instant createdAt, boolean privateContent,
      boolean published, String imageUrl,
      String quality, String outputFormat, Integer pixelWidth, Integer pixelHeight, String contentType,
      List<Map<String,Object>> tags, List<String> aiTags, UUID modelId, String modelName, Long taskChargedPoints,
      String mediaType, Integer durationSeconds, String videoMode, Long byteSize) {}
  public record CreationsPage(List<Creation> items, String nextCursor, long total, boolean timeFiltered) {}
}
