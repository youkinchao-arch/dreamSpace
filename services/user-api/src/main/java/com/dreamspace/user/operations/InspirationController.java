package com.dreamspace.user.operations;

import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.user.profile.PublicAuthorService;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Public feed containing only approved, published inspiration metadata. */
@RestController
@RequestMapping("/api/user/inspirations")
public class InspirationController {
  private final JdbcTemplate jdbc;
  private final ObjectStorage storage;
  private final PublicAuthorService inspirations;

  public InspirationController(JdbcTemplate jdbc, ObjectStorage storage) {
    this.jdbc = jdbc;
    this.storage = storage;
    this.inspirations = new PublicAuthorService(jdbc);
  }

  @org.springframework.beans.factory.annotation.Autowired
  public InspirationController(JdbcTemplate jdbc, ObjectStorage storage, PublicAuthorService inspirations) {
    this.jdbc = jdbc;
    this.storage = storage;
    this.inspirations = inspirations;
  }

  @GetMapping
  public ResponseEntity<List<Map<String, Object>>> list() {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(inspirations.feed());
  }

  @GetMapping("/feed")
  public ResponseEntity<PublicAuthorService.InspirationPage> discovery(
      @org.springframework.web.bind.annotation.RequestParam(required=false) String category,
      @org.springframework.web.bind.annotation.RequestParam(required=false) String tag,
      @org.springframework.web.bind.annotation.RequestParam(required=false, name="q") String query,
      @org.springframework.web.bind.annotation.RequestParam(required=false) String cursor,
      @org.springframework.web.bind.annotation.RequestParam(defaultValue="24") int limit) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store")
        .body(inspirations.inspirationFeed(category, tag, query, cursor, limit));
  }

  @GetMapping("/tags")
  public ResponseEntity<List<Map<String,Object>>> tags(
      @org.springframework.web.bind.annotation.RequestParam(required=false) String category,
      @org.springframework.web.bind.annotation.RequestParam(defaultValue="") String q,
      @org.springframework.web.bind.annotation.RequestParam(defaultValue="12") int limit) {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store")
        .body(inspirations.inspirationTagSuggestions(category, q, limit));
  }

  @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Void> invalidParameter() {
    return ResponseEntity.badRequest().header(HttpHeaders.CACHE_CONTROL,"no-store").build();
  }

  @GetMapping("/{inspirationId}")
  public ResponseEntity<Map<String,Object>> detail(@PathVariable UUID inspirationId) {
    var work = inspirations.inspirationDetail(inspirationId, storage::exists);
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(work);
  }

  @GetMapping("/{assetId}/image")
  public ResponseEntity<InputStreamResource> image(@PathVariable UUID assetId) {
    final java.util.Map<String,Object> asset;
    try {
      asset = jdbc.queryForMap("""
          select a.object_key,coalesce(a.content_type,'image/png') content_type from inspiration_items i
          join generation_assets a on a.id=i.asset_id
        join generation_tasks t on t.id=a.task_id
          where not t.is_private and a.media_type='image' and a.storage_deleted_at is null and i.asset_id=? and i.publish_status='published'
            and i.review_status='approved' and a.review_status='approved'
          """, assetId);
    } catch (org.springframework.dao.EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "灵感图片不存在或暂未公开");
    }
    String key=String.valueOf(asset.get("object_key"));
    if (!storage.exists(key)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "灵感图片文件不存在");
    InputStream image = storage.get(key);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(String.valueOf(asset.get("content_type"))))
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .header("X-Content-Type-Options", "nosniff")
        .body(new InputStreamResource(image));
  }
  @GetMapping("/{inspirationId}/{part:cover|video}")
  public ResponseEntity<InputStreamResource> video(@PathVariable UUID inspirationId, @PathVariable String part,
      @org.springframework.web.bind.annotation.RequestHeader(value=HttpHeaders.RANGE,required=false) String range) {
    var rows = jdbc.queryForList("""
        select a.object_key,a.cover_key,a.byte_size,a.cover_size
        from inspiration_items i join generation_assets a on a.id=i.asset_id
        join generation_tasks t on t.id=a.task_id
        where i.id=? and i.publish_status='published' and i.review_status='approved'
          and a.review_status='approved' and not t.is_private and a.storage_deleted_at is null
          and a.media_type='video' and t.media_type='video'
        """,inspirationId);
    if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    return com.dreamspace.shared.video.PrivateVideo.stream(storage,rows.getFirst(),inspirationId,range,"cover".equals(part),false);
  }

  // Keep expected image unavailability from being remapped to 500 by the legacy global advice.
  @org.springframework.web.bind.annotation.ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> unavailable(ResponseStatusException error) {
    return ResponseEntity.status(error.getStatusCode()).header(HttpHeaders.CACHE_CONTROL,"no-store").build();
  }

}
