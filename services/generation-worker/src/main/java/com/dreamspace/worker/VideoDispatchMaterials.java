package com.dreamspace.worker;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.video.*;
import java.io.*;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Resolve the exact reserved set just before its one submission. Grants are never present in task JSON. */
final class VideoDispatchMaterials {
  private final JdbcTemplate jdbc;
  private final ObjectStorage storage;
  private final CredentialCipher cipher;

  VideoDispatchMaterials(JdbcTemplate jdbc,ObjectStorage storage,CredentialCipher cipher) {
    this.jdbc=jdbc; this.storage=storage; this.cipher=cipher;
  }

  List<VideoMaterials.Item> prepare(UUID task,UUID lease,VideoMaterials limits,
                                    VideoMaterials.Counts expected,String prompt) throws IOException {
    if (expected==null) return List.of();
    if (limits==null || expected.total()<1 || expected.total()>22) throw new IOException("Invalid reference count");
    var sources=jdbc.queryForList("""
        select m.position,m.kind,m.encrypted_url,m.upload_id,m.delivery_origin,
               u.object_key,u.content_type,u.byte_size,u.sha256
        from video_task_materials m
        join generation_tasks t on t.id=m.task_id and t.user_id=m.user_id
        join video_jobs j on j.task_id=m.task_id
        left join video_material_uploads u on (u.id,u.user_id,u.kind)=(m.upload_id,m.user_id,m.kind) and u.ready
        where t.id=? and t.deleted_at is null and t.status='running'
          and j.stage='submitting' and j.lease=? and j.lease_until>now() order by m.position
        """,task,lease);
    if (sources.size()!=expected.total()) throw new IOException("Incomplete video references");
    var items=new ArrayList<VideoMaterials.Item>();
    var grants=new LinkedHashMap<Integer,String>();
    for (var row:sources) {
      int pos=((Number)row.get("position")).intValue();
      if (pos!=items.size()+1) throw new IOException("Invalid video reference order");
      String url;
      if (row.get("upload_id")==null) url=cipher.decrypt((String)row.get("encrypted_url"));
      else {
        String origin=VideoMaterialLink.origin((String)row.get("delivery_origin"));
        if (origin.isEmpty() || row.get("object_key")==null) throw new IOException("Missing private media");
        verify(row);
        String token=VideoMaterialLink.token();
        grants.put(pos,VideoMaterialLink.hash(token));
        url=origin+VideoMaterialLink.ACCESS+token;
      }
      items.add(new VideoMaterials.Item((String)row.get("kind"),null,url));
    }
    if (!limits.validate(items,prompt).equals(expected)) throw new IOException("Video references changed");
    VideoMaterialLink.requirePublic(items.stream().map(VideoMaterials.Item::url).toList());
    for (var grant:grants.entrySet()) {
      if (jdbc.update("""
          update video_task_materials m set grant_hash=?,grant_until=now()+interval '30 minutes'
          from video_jobs j where j.task_id=m.task_id and m.task_id=? and m.position=?
            and j.lease=? and j.stage='submitting' and j.lease_until>now()
          """,grant.getValue(),task,grant.getKey(),lease)!=1) throw new IOException("Lost video lease");
    }
    return items;
  }

  private void verify(Map<String,Object> row) throws IOException {
    long length=((Number)row.get("byte_size")).longValue();
    if (length<=0 || length>("image".equals(row.get("kind"))?VideoMaterials.IMAGE_BYTES:VideoMaterials.VIDEO_BYTES))
      throw new IOException("Invalid upload length");
    try (var source=storage.open((String)row.get("object_key"),0,length,length)) {
      var hash=MessageDigest.getInstance("SHA-256");
      byte[] block=new byte[65536];
      long read=0;
      for (int n;(n=source.read(block))!=-1;) {
        if ((read+=n)>length) throw new IOException("Video upload too large");
        hash.update(block,0,n);
      }
      if (read!=length || !HexFormat.of().formatHex(hash.digest()).equals(row.get("sha256")))
        throw new IOException("Video upload changed");
    } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }
}
