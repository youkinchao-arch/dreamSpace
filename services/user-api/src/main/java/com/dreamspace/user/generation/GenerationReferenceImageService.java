package com.dreamspace.user.generation;

import com.dreamspace.shared.images.GptImage2Parameters;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GenerationReferenceImageService {
  private final JdbcTemplate jdbc;
  private final ObjectStorage storage;
  private final GenerationOptionsService options;

  public GenerationReferenceImageService(JdbcTemplate jdbc, ObjectStorage storage, GenerationOptionsService options) {
    this.jdbc = jdbc; this.storage = storage; this.options = options;
  }

  @Transactional
  public UploadView upload(UUID userId, byte[] bytes) {
    options.requireRoute(true);
    var metadata = ImagePayloadValidator.validate(bytes);
    UUID id = UUID.randomUUID();
    String referenceKey = "reference/" + id;
    String storageKey = "generation-reference/" + userId + "/" + id + extension(metadata.contentType());
    storage.put(storageKey, new ByteArrayInputStream(bytes), bytes.length, metadata.contentType());
    try {
      jdbc.update("""
          insert into generation_reference_uploads(id,reference_key,user_id,object_key,content_type,pixel_width,pixel_height,byte_size,sha256)
          values (?,?,?,?,?,?,?,?,?)
          """, id, referenceKey, userId, storageKey, metadata.contentType(), metadata.width(), metadata.height(),
          metadata.byteSize(), sha256(bytes));
    } catch (RuntimeException failure) {
      try { storage.delete(storageKey); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
      throw failure;
    }
    return new UploadView(referenceKey, metadata.contentType(), metadata.width(), metadata.height(), metadata.byteSize());
  }

  public DownloadView get(UUID userId, UUID id) {
    var values = jdbc.queryForList("""
        select object_key,content_type,pixel_width,pixel_height,byte_size
        from generation_reference_uploads
        where id=? and user_id=? and deleted_at is null and (expires_at is null or expires_at>now())
        """, id, userId);
    if (values.isEmpty()) throw new ReferenceImageNotFoundException();
    var row = values.getFirst();
    String key = String.valueOf(row.get("object_key"));
    if (!storage.exists(key)) throw new ReferenceImageNotFoundException();
    return new DownloadView(storage.get(key), String.valueOf(row.get("content_type")),
        ((Number)row.get("pixel_width")).intValue(), ((Number)row.get("pixel_height")).intValue());
  }

  @Transactional
  public void discard(UUID userId, UUID id) {
    var values = jdbc.queryForList("select reference_key from generation_reference_uploads where id=? and user_id=? and deleted_at is null for update", id, userId);
    if (values.isEmpty()) throw new ReferenceImageNotFoundException();
    String referenceKey = String.valueOf(values.getFirst().get("reference_key"));
    Integer attached = jdbc.queryForObject("select count(*) from generation_tasks where reference_object_key=? and deleted_at is null", Integer.class, referenceKey);
    if (attached != null && attached > 0) throw new ReferenceImageInUseException();
    jdbc.update("update generation_reference_uploads set expires_at=now() where id=? and user_id=?", id, userId);
  }

  private static String extension(String mime) {
    return switch (mime) { case "image/png" -> ".png"; case "image/jpeg" -> ".jpg"; case "image/webp" -> ".webp"; default -> throw new IllegalArgumentException("Unsupported reference image type"); };
  }
  private static String sha256(byte[] bytes) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  public record UploadView(String referenceObjectKey, String contentType, int width, int height, long byteSize) {}
  public record DownloadView(InputStream stream, String contentType, int width, int height) {}
  public static class ReferenceImageNotFoundException extends RuntimeException {}
  public static class ReferenceImageInUseException extends RuntimeException {}
}
