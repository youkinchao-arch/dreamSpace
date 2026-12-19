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

  public InspirationController(JdbcTemplate jdbc, ObjectStorage storage) {
    this.jdbc = jdbc;
    this.storage = storage;
  }

  @GetMapping
  public ResponseEntity<List<Map<String, Object>>> list() {
    return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"no-store").body(new PublicAuthorService(jdbc).feed());
  }

  @GetMapping("/{assetId}/image")
  public ResponseEntity<InputStreamResource> image(@PathVariable UUID assetId) {
    final java.util.Map<String,Object> asset;
    try {
      asset = jdbc.queryForMap("""
          select a.object_key,coalesce(a.content_type,'image/png') content_type from inspiration_items i
          join generation_assets a on a.id=i.asset_id
        join generation_tasks t on t.id=a.task_id
          where not t.is_private and a.storage_deleted_at is null and i.asset_id=? and i.publish_status='published'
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
  // Keep expected image unavailability from being remapped to 500 by the legacy global advice.
  @org.springframework.web.bind.annotation.ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> unavailable(ResponseStatusException error) {
    return ResponseEntity.status(error.getStatusCode()).header(HttpHeaders.CACHE_CONTROL,"no-store").build();
  }

}
