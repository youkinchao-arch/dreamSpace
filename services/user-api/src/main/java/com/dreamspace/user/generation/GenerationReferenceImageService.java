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
  private final ImageQuoteService quotes;

  private final VideoQuoteService video;

  public GenerationReferenceImageService(JdbcTemplate jdbc,ObjectStorage storage,GenerationOptionsService options,ImageQuoteService quotes) {
    this(jdbc,storage,options,quotes,null);
  }
  @org.springframework.beans.factory.annotation.Autowired
  public GenerationReferenceImageService(JdbcTemplate jdbc, ObjectStorage storage, GenerationOptionsService options, ImageQuoteService quotes,VideoQuoteService video) {
    this.video=video;
    this.jdbc = jdbc; this.storage = storage; this.options = options; this.quotes=quotes;
  }

  @Transactional
  public UploadView upload(UUID userId, byte[] bytes,UUID modelId,String modelVersion,String mode) {
    boolean clip="first".equals(mode) || "single".equals(mode);
    var ref=clip?video.upload(modelId,modelVersion,mode):null;
    var offer=!clip && (modelId!=null || modelVersion!=null || mode!=null) ? quotes.requireUpload(modelId,modelVersion,mode) : null;
    if (!clip && offer==null) options.requireRoute(true);
    if (offer!=null && bytes.length>offer.maxBytes() || ref!=null && bytes.length>ref.maxBytes())
      throw new ImageQuoteService.ReferenceSelectionException(false);
    var metadata = ImagePayloadValidator.validate(bytes);
    boolean swapped=com.dreamspace.shared.video.VideoReference.swapped(bytes);
    int w=clip && swapped?metadata.height():metadata.width(), h=clip && swapped?metadata.width():metadata.height();
    if (offer!=null && !offer.allowsFile(metadata.contentType(),w,h,metadata.byteSize()))
      throw new ImageQuoteService.ReferenceSelectionException(false);
    if (ref!=null) {
      try { ref.ratio(metadata.contentType(),w,h,metadata.byteSize()); }
      catch (IllegalArgumentException ex) { throw new GenerationTaskService.InvalidTaskException(ex.getMessage()); }
    }
    UUID id = UUID.randomUUID();
    String referenceKey = "reference/" + id;
    String storageKey = "generation-reference/" + userId + "/" + id + extension(metadata.contentType());
    storage.put(storageKey, new ByteArrayInputStream(bytes), bytes.length, metadata.contentType());
    try {
      jdbc.update("""
          insert into generation_reference_uploads(id,reference_key,user_id,object_key,content_type,pixel_width,pixel_height,byte_size,sha256,display_swap)
          values (?,?,?,?,?,?,?,?,?,?)
          """, id, referenceKey, userId, storageKey, metadata.contentType(), metadata.width(), metadata.height(),
          metadata.byteSize(), sha256(bytes),swapped);
    } catch (RuntimeException failure) {
      try { storage.delete(storageKey); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
      throw failure;
    }
    return new UploadView(referenceKey, metadata.contentType(), w, h, metadata.byteSize());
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

  public ReferenceMetadata metadata(UUID userId, UUID id, boolean videoInput) {
    var rows=jdbc.queryForList("""
        select content_type,pixel_width,pixel_height,byte_size,display_swap,object_key from generation_reference_uploads
        where id=? and user_id=? and deleted_at is null and (expires_at is null or expires_at>now())
        """,id,userId);
    if (rows.isEmpty()) throw new ImageQuoteService.ReferenceSelectionException(true);
    var row=rows.getFirst();
    int w=(int)row.get("pixel_width"),h=(int)row.get("pixel_height");
    long size=((Number)row.get("byte_size")).longValue();
    boolean swap=videoInput && VideoQuoteService.displaySwap(storage,row,size);
    return new ReferenceMetadata((String)row.get("content_type"),swap?h:w,swap?w:h,size);
  }

  public record ReferenceMetadata(String contentType,int width,int height,long byteSize) {}

  @Transactional
  public void discard(UUID userId, UUID id) {
    var values = jdbc.queryForList("select reference_key from generation_reference_uploads where id=? and user_id=? and deleted_at is null for update", id, userId);
    if (values.isEmpty()) throw new ReferenceImageNotFoundException();
    Integer attached = jdbc.queryForObject("select count(*) from generation_reference_bindings where upload_id=? and not releasable", Integer.class,id);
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
