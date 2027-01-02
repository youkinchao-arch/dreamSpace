package com.dreamspace.user.generation;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.video.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import static com.dreamspace.user.generation.GenerationTaskService.InvalidTaskException;

@Service
final class VideoMaterialService {
  static final String INVALID="当前视频模型不支持这组参考素材";
  static final String EXPIRED="参考素材已失效，请移除后重新添加";
  static final String BAD_URL="请使用可公开访问的 HTTPS 素材直链";
  static final String DISABLED="当前站点暂不支持本地文件，请使用公网 HTTPS 直链";
  private final JdbcTemplate jdbc;
  private final CredentialCipher cipher;
  private final String origin;

  VideoMaterialService(JdbcTemplate jdbc,@Value("${USER_PUBLIC_URL:}") String site,
                       @Value("${ADMIN_CREDENTIAL_ENCRYPTION_KEY:${dream-space.user.credential-encryption-key:}}") String key,
                       @Value("${ADMIN_CREDENTIAL_ENCRYPTION_KEY_PREVIOUS:${dream-space.user.credential-encryption-key-previous:}}") String previous) {
    this.jdbc=jdbc;
    this.cipher=new CredentialCipher(key,previous);
    this.origin=VideoMaterialLink.origin(site);
  }

  boolean uploadEnabled() { return !origin.isEmpty(); }

  boolean ready() {
    // Avoid accepting references while any active worker would still submit a text-only request.
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select bool_and(supports_materials) from video_worker_capabilities
        where ready and checked_at>now()-interval '90 seconds'
        """,Boolean.class));
  }

  VideoMaterials.Counts validate(UUID user, VideoQuoteService.Input input, VideoCatalog.Offer offer, boolean lock) {
    var items=input.materials()==null?List.<VideoMaterials.Item>of():input.materials();
    if (offer.materials()==null || !"text".equals(input.mode())) {
      if (!items.isEmpty()) throw new InvalidTaskException(INVALID);
      return null;
    }
    var external=new ArrayList<String>();
    var uploads=new TreeMap<UUID,String>();
    if (items.size()>22) throw new InvalidTaskException(INVALID);
    for (var item:items) {
      if (item==null) throw new InvalidTaskException(INVALID);
      if (item.url()!=null) external.add(item.url());
      if (item.uploadId()!=null) uploads.put(item.uploadId(),item.kind());
    }
    try {
      external.forEach(VideoMaterialLink::check);
    } catch (IllegalArgumentException invalid) { throw new InvalidTaskException(BAD_URL); }
    VideoMaterials.Counts counts;
    try { counts=offer.materials().validate(items,input.prompt()); }
    catch (IllegalArgumentException invalid) { throw new InvalidTaskException(INVALID); }
    if (items.isEmpty()) return null;
    if (!ready()) throw new InvalidTaskException(INVALID);
    // Reject malformed and over-limit sets before DNS. No lookups under an account or upload lock.
    if (!lock) {
      try { VideoMaterialLink.requirePublic(external); }
      catch (IllegalArgumentException invalid) { throw new InvalidTaskException(BAD_URL); }
    }
    if (!uploads.isEmpty()) {
      if (!uploadEnabled()) throw new InvalidTaskException(DISABLED);
      var matches=jdbc.queryForList("""
          select id,kind from video_material_uploads
          where user_id=? and id=any(?::uuid[]) and ready and expires_at>clock_timestamp()
          order by id
          """+(lock?" for share":""),user,uploads.keySet().toArray(UUID[]::new));
      if (matches.size()!=uploads.size() || matches.stream().anyMatch(row->
          !row.get("kind").equals(uploads.get(row.get("id"))))) throw new InvalidTaskException(EXPIRED);
    }
    return counts;
  }

  // The retryable task request carries an opaque key; Redis stores only a short-lived encrypted list.
  String seal(List<VideoMaterials.Item> items,com.fasterxml.jackson.databind.ObjectMapper json) {
    if (items==null || items.isEmpty()) return null;
    try { return cipher.encrypt(json.writeValueAsString(items)); }
    catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw new InvalidTaskException(INVALID); }
  }

  List<VideoMaterials.Item> unseal(String ciphertext,com.fasterxml.jackson.databind.ObjectMapper json) {
    if (ciphertext==null) return null;
    try { return List.of(json.readValue(cipher.decrypt(ciphertext),VideoMaterials.Item[].class)); }
    catch (com.fasterxml.jackson.core.JsonProcessingException | RuntimeException error) {
      throw new InvalidTaskException(EXPIRED);
    }
  }

  // Called in the task/reservation transaction. External links stay out of task views and logs.
  void attach(UUID user,UUID task,List<VideoMaterials.Item> items) {
    if (items==null) return;
    int position=0;
    for (var item:items) {
      jdbc.update("""
          insert into video_task_materials(task_id,user_id,position,kind,upload_id,encrypted_url,delivery_origin)
          values(?,?,?,?,?,?,?)
          """,task,user,++position,item.kind(),item.uploadId(),
          item.url()==null?null:cipher.encrypt(item.url()),item.uploadId()==null?null:origin);
    }
  }
}
