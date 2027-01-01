package com.dreamspace.user.generation;

import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.user.auth.UserAuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/user/generation")
public class GenerationAssetController {
  private final UserAuthService auth; private final JdbcTemplate jdbc; private final ObjectStorage storage;
  public GenerationAssetController(UserAuthService a,JdbcTemplate j,ObjectStorage s){auth=a;jdbc=j;storage=s;}
  @GetMapping("/tasks/{taskId}/assets")
  public Object list(HttpServletRequest r,@PathVariable UUID taskId) {
    UUID uid=session(r).userId();
    return jdbc.queryForList("""
        select a.id,a.asset_index,a.review_status,(a.review_status='approved') as downloadable,
               a.media_type,a.duration_ms,a.pixel_width,a.pixel_height,a.byte_size
        from generation_assets a join generation_tasks t on t.id=a.task_id
        where a.task_id=? and t.deleted_at is null and a.storage_deleted_at is null and t.user_id=?
          and (a.media_type='image' or a.review_status='approved' and t.status='succeeded')
        order by a.asset_index
        """,taskId,uid);
  }

  @GetMapping("/assets/{assetId}/download")
  public ResponseEntity<InputStreamResource> download(HttpServletRequest r,@PathVariable UUID assetId) {
    return media(r,assetId,true,false);
  }
  @GetMapping("/assets/{assetId}/play")
  public ResponseEntity<InputStreamResource> play(HttpServletRequest r,@PathVariable UUID assetId) {
    return media(r,assetId,false,false);
  }
  @GetMapping("/assets/{assetId}/cover")
  public ResponseEntity<InputStreamResource> cover(HttpServletRequest r,@PathVariable UUID assetId) {
    return media(r,assetId,false,true);
  }

  private ResponseEntity<InputStreamResource> media(HttpServletRequest r,UUID assetId,boolean download,boolean cover) {
    UUID uid=session(r).userId();
    final java.util.Map<String,Object> asset;
    try {
      asset=jdbc.queryForMap("""
          select a.object_key,coalesce(a.content_type,'image/png') content_type,a.media_type,a.byte_size,a.cover_key,a.cover_size
          from generation_assets a join generation_tasks t on t.id=a.task_id where a.id=? and t.deleted_at is null
            and a.storage_deleted_at is null and t.user_id=? and a.review_status='approved'
            and (a.media_type='image' or t.status='succeeded')
          """,assetId,uid);
    } catch (org.springframework.dao.EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在或尚未通过审核");
    }
    if ("video".equals(asset.get("media_type")))
      return com.dreamspace.shared.video.PrivateVideo.stream(storage,asset,assetId,r.getHeader("Range"),cover,download);
    if (!download) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    String key=String.valueOf(asset.get("object_key"));
    String mime=String.valueOf(asset.get("content_type"));
    if(!storage.exists(key)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图片文件不存在");
    return ResponseEntity.ok().contentType(MediaType.parseMediaType(mime)).header(HttpHeaders.CACHE_CONTROL,"no-store")
        .header("X-Content-Type-Options","nosniff")
        .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"dream-"+assetId+extension(mime)+"\"")
        .body(new InputStreamResource(storage.get(key)));
  }
  private static String extension(String mime){return switch(mime){case "image/jpeg"->".jpg";case "image/webp"->".webp";default->".png";};}
  private UserAuthService.Session session(HttpServletRequest r){String h=r.getHeader("Authorization");if(h==null||!h.startsWith("Bearer "))throw new UserAuthService.UnauthorizedException();return auth.require(h.substring(7));}
  // Keep expected image unavailability from being remapped to 500 by the legacy global advice.
  @org.springframework.web.bind.annotation.ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Void> unavailable(ResponseStatusException error) {
    return ResponseEntity.status(error.getStatusCode()).header(HttpHeaders.CACHE_CONTROL,"no-store").build();
  }

}
