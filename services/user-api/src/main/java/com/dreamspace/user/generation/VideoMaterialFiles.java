package com.dreamspace.user.generation;

import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.video.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.dreamspace.user.generation.GenerationTaskService.*;

@Service
final class VideoMaterialFiles {
  static final String FILE="请使用不超过 10 MB 的 PNG、JPEG 图片或不超过 100 MB 的 MP4 视频";
  private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(VideoMaterialFiles.class);
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final ObjectStorage storage;
  private final Semaphore permits=new Semaphore(4);
  private final VideoMaterialService media;

  VideoMaterialFiles(JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectStorage storage,VideoMaterialService media) {
    this.jdbc=jdbc;
    this.tx=new TransactionTemplate(manager);
    this.storage=storage;
    this.media=media;
  }

  record Upload(UUID uploadId,String kind,long size,Instant expiresAt) {}

  Upload upload(UUID user,String mime,long length,InputStream body) {
    if (!media.uploadEnabled()) throw new InvalidTaskException(VideoMaterialService.DISABLED);
    boolean video="video/mp4".equals(mime);
    if (!video && !"image/jpeg".equals(mime) && !"image/png".equals(mime)
        || length<=0 || length>(video?VideoMaterials.VIDEO_BYTES:VideoMaterials.IMAGE_BYTES)) throw new InvalidTaskException(FILE);
    if (!permits.tryAcquire()) throw new RateLimitExceededException(5);
    Path path=null;
    try {
      var digest=MessageDigest.getInstance("SHA-256");
      path=Files.createTempFile("ds-material-",video?".mp4":".img");
      try (var target=new DigestOutputStream(Files.newOutputStream(path),digest)) {
        var buffer=new byte[65536];
        long remaining=length;
        while (remaining>0) {
          int count=body.read(buffer,0,(int)Math.min(buffer.length,remaining));
          if (count<=0) throw new InvalidTaskException(FILE);
          target.write(buffer,0,count);
          remaining-=count;
        }
        if (body.read()!=-1) throw new InvalidTaskException(FILE);
      }
      if (video) Mp4Reference.check(path);
      else if (!mime.equals(ImagePayloadValidator.validate(Files.readAllBytes(path)).contentType())) throw new InvalidTaskException(FILE);
      return save(user,mime,length,video?"video":"image",path,HexFormat.of().formatHex(digest.digest()));
    } catch (IOException | ImagePayloadValidator.InvalidImageException invalid) {
      throw new InvalidTaskException(FILE);
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    finally {
      permits.release();
      try { if (path!=null) Files.deleteIfExists(path); }
      catch (IOException ignored) { log.warn("Video reference temporary file cleanup failed"); }
    }
  }

  private Upload save(UUID user,String mime,long length,String kind,Path file,String hash) throws IOException {
    UUID id=UUID.randomUUID();
    String key="video-reference/"+user+"/"+id;
    // The staging row lets cleanup recover from an interrupted PUT. Never hold a DB lock during that PUT.
    tx.executeWithoutResult(status->{
      jdbc.queryForObject("select id from users where id=? for update",UUID.class,user);
      if (!Boolean.TRUE.equals(jdbc.queryForObject("""
          select count(*)<32 and coalesce(sum(byte_size),0)+?<=500000000
          from video_material_uploads where user_id=? and expires_at>now()
          """,Boolean.class,length,user))) throw new RateLimitExceededException(60);
      jdbc.update("""
          insert into video_material_uploads(id,user_id,kind,object_key,content_type,byte_size,sha256,expires_at)
          values(?,?,?,?,?,?,?,now()+interval '30 minutes')
          """,id,user,kind,key,mime,length,hash);
    });
    try {
      storage.putFile(key,file,mime,hash);
      var expires=jdbc.queryForObject("""
          update video_material_uploads set ready=true,expires_at=now()+interval '24 hours'
          where id=? and not ready and expires_at>now() returning expires_at
          """,OffsetDateTime.class,id);
      return new Upload(id,kind,length,expires.toInstant());
    } catch (IOException | RuntimeException problem) {
      jdbc.update("update video_material_uploads set expires_at=now() where id=? and not ready",id);
      throw new IllegalStateException("Video reference storage unavailable");
    }
  }

  void discard(UUID user,UUID id) {
    tx.executeWithoutResult(status->{
      var owned=jdbc.queryForList("select id from video_material_uploads where user_id=? and id=? and ready for update",user,id);
      if (!owned.isEmpty()) jdbc.update("""
          update video_material_uploads set expires_at=now() where id=?
          and not exists (select from video_task_materials where upload_id=?)
          """,id,id);
    });
  }

  Map<String,Object> resolve(String token) {
    if (!token.matches("[a-zA-Z0-9_-]{43}") || !media.uploadEnabled()) return null;
    var rows=jdbc.queryForList("""
        select u.object_key,u.content_type,u.byte_size from video_task_materials m
        join video_material_uploads u on (u.id,u.user_id,u.kind)=(m.upload_id,m.user_id,m.kind)
        join video_jobs j on j.task_id=m.task_id
        join generation_tasks t on t.id=m.task_id and t.user_id=m.user_id
        where m.grant_hash=? and m.grant_until>now() and u.ready and t.deleted_at is null
          and j.stage in ('submitting','polling','manual')
        """,VideoMaterialLink.hash(token));
    return rows.size()==1?rows.getFirst():null;
  }

  @Scheduled(fixedDelay=300000,initialDelay=45000)
  void clean() {
    // Once no new POST is possible, drop external links; keep upload access only for the active fetch window.
    jdbc.update("""
        delete from video_task_materials m using video_jobs j where j.task_id=m.task_id
        and j.stage not in ('queued','submitting') and
        (j.stage not in ('polling','manual') or m.grant_until is null or m.grant_until<=now())
        """);
    var expired=jdbc.queryForList("""
        update video_material_uploads set ready=false,expires_at=now()+interval '5 minutes' where id in (
          select u.id from video_material_uploads u where expires_at<=now()
          and not exists (select from video_task_materials where upload_id=u.id)
          order by expires_at limit 40 for update skip locked
        ) returning id,object_key
        """);
    for (var row:expired) {
      try {
        storage.delete((String)row.get("object_key"));
        jdbc.update("delete from video_material_uploads where id=? and not ready",row.get("id"));
      } catch (RuntimeException failure) {
        log.warn("Expired video reference cleanup will be retried");
      }
    }
  }
}
