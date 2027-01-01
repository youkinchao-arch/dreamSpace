package com.dreamspace.worker;

import com.dreamspace.shared.images.ImageAdapter;
import com.dreamspace.shared.images.ImageDownloadStatus;
import com.dreamspace.shared.images.ImageProfile;
import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.storage.ObjectStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Only holds a GET transport. This path never receives an endpoint credential, prompt or generation client. */
final class ImageDownloadRecovery {
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final ObjectStorage storage;
  private final CredentialCipher cipher;
  private final ObjectMapper json;
  private final HttpImageProvider.Download downloads;

  ImageDownloadRecovery(JdbcTemplate db, ObjectStorage storage, CredentialCipher cipher, ObjectMapper json,
                        HttpImageProvider.Download downloads) {
    this.db=db;
    this.tx=new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
    this.storage=storage;
    this.cipher=cipher;
    this.json=json;
    this.downloads=downloads;
  }

  private record Work(UUID task, int attempt, Integer unit, int count, String encrypted, UUID lease) {
    @Override public String toString() { return "Work["+task+","+attempt+"]"; }
  }

  /** Called only for a due reconciliation. Re-check scheduling under the task lock after a manual nudge. */
  void run(UUID task) {
    var work=tx.execute(ignored -> claim(task));
    if (work==null) return;
    String error;
    try { error=retrieve(work); }
    catch (RuntimeException unavailable) { error="storage"; }
    finish(work,error);
  }

  private Work claim(UUID task) {
    var rows=db.queryForList("""
        select d.attempt_no,a.unit_index,a.upstream_image_count,d.encrypted_result,d.state,d.auto_tries,
          d.lease_until>now() busy,r.deadline_at<=now() expired,d.retry_at>now() early,
          (a.response_status between 200 and 299 and a.upstream_image_count between 1 and t.image_count
            and a.lifecycle_state in ('response_received','assets_persisting')
            and (not t.per_image and a.unit_index is null or t.per_image and a.upstream_image_count=1
              and exists(select 1 from generation_image_units u where u.task_id=t.id and u.unit_index=a.unit_index
                and u.attempt_no=d.attempt_no and u.state='unknown'))) valid
        from generation_tasks t join generation_reconciliations r on r.task_id=t.id
        join generation_image_receipts d on d.task_id=t.id
        join task_attempts a on a.task_id=t.id and a.attempt_no=d.attempt_no
        where t.id=? and t.media_type='image' and t.status='reconciliation_required' and t.claim_token is null
          and r.resolved_at is null and d.encrypted_result is not null for update of t,r,d
        """,task);
    if (rows.isEmpty()) return null;
    var row=rows.getFirst();
    if (Boolean.TRUE.equals(row.get("busy"))) {
      schedule(task,"d.lease_until");
      return null;
    }
    if (Boolean.TRUE.equals(row.get("expired"))) {
      db.update("""
          update generation_image_receipts set state='expired',encrypted_result=null,lease=null,lease_until=null,
            revision=revision+1,updated_at=now() where task_id=?
          """,task);
      return null;
    }
    if ("fetching".equals(row.get("state"))) {
      // The previous worker died or lost its lease. Keep its attempt consumed but allow a manual retry.
      db.update("""
          update generation_image_receipts set state='waiting',lease=null,lease_until=null,
            failure_code='interrupted',revision=revision+1,updated_at=now() where task_id=?
          """,task);
    }
    boolean manual="queued".equals(row.get("state"));
    if (!Boolean.TRUE.equals(row.get("valid"))
        || !manual && ((Number)row.get("auto_tries")).intValue()>=ImageDownloadStatus.AUTO_LIMIT) {
      schedule(task,"r.deadline_at");
      return null;
    }
    if (!manual && Boolean.TRUE.equals(row.get("early"))) {
      schedule(task,"least(d.retry_at,r.deadline_at)");
      return null;
    }
    UUID lease=UUID.randomUUID();
    db.update("""
        update generation_image_receipts set state='fetching',lease=?,lease_until=now()+interval '90 seconds',
          auto_tries=auto_tries+case when state='queued' then 0 else 1 end,revision=revision+1,updated_at=now()
        where task_id=?
        """,lease,task);
    schedule(task,"d.lease_until");
    Number unit=(Number)row.get("unit_index");
    return new Work(task,((Number)row.get("attempt_no")).intValue(),unit==null?null:unit.intValue(),
        ((Number)row.get("upstream_image_count")).intValue(),(String)row.get("encrypted_result"),lease);
  }

  private void schedule(UUID task,String when) {
    db.update("""
        update generation_reconciliations r set next_check_at=%s from generation_image_receipts d
        where d.task_id=r.task_id and r.task_id=? and r.resolved_at is null
        """.formatted(when),task);
  }

  private String retrieve(Work work) {
    ImageResultReceipt receipt;
    ImageProfile profile;
    try {
      receipt=json.readValue(cipher.decrypt(work.encrypted()),ImageResultReceipt.class);
      receipt.check(work.task(),work.attempt(),work.unit(),work.count());
      profile=ImageAdapter.LEGACY.equals(receipt.adapter())?null:ImageProfile.of(receipt.adapter());
      if (profile!=null && (profile.gemini() || profile.sequential()!=(work.unit()!=null))) return "receipt";
    } catch (IOException | RuntimeException invalid) { return "receipt"; }

    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
    String error=null;
    for (int i=0;i<work.count();i++) {
      int index=work.unit()==null ? i : work.unit();
      if (exists(work.task(),index)) continue;
      String url=receipt.urls().get(i);
      if (url.isEmpty()) { error="format"; continue; }
      long remaining=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
      if (remaining<=0) return "timeout";
      ImageProvider.Image image;
      try {
        byte[] bytes=downloads.get(URI.create(url),(int)remaining);
        image=HttpImageProvider.validate(bytes,profile,receipt.format(),receipt.size(),null);
      } catch (HttpImageProvider.InvalidOutput invalid) { error="format"; continue; }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return "interrupted"; }
        catch (Exception failed) { error=ImageDownloadFailure.code(failed); continue; }
      if (!persist(work,index,image)) return "storage";
    }
    return error;
  }

  private boolean exists(UUID task,int index) {
    for (String mime:List.of("image/png","image/jpeg","image/webp"))
      if (storage.exists(GenerationTaskConsumer.assetKey(task,index,mime))) return true;
    return false;
  }

  private boolean owns(Work work) {
    return !db.queryForList("""
        select t.id from generation_tasks t join generation_image_receipts d on d.task_id=t.id
        join generation_reconciliations r on r.task_id=t.id
        where t.id=? and t.status='reconciliation_required' and d.attempt_no=? and d.state='fetching'
          and d.lease=? and d.lease_until>clock_timestamp() and r.resolved_at is null for update of t,r,d
        """,work.task(),work.attempt(),work.lease()).isEmpty();
  }

  private boolean persist(Work work,int index,ImageProvider.Image image) {
    String key=GenerationTaskConsumer.assetKey(work.task(),index,image.contentType());
    String digest=GenerationTaskConsumer.sha256(image.bytes());
    // Commit the expected digest before PUT. An interrupted write can then be recovered by inspection.
    if (work.unit()!=null && !Boolean.TRUE.equals(tx.execute(ignored -> owns(work) && db.update("""
        update generation_image_units set object_key=?,object_digest=?,updated_at=now()
        where task_id=? and unit_index=? and attempt_no=? and state='unknown'
          and (object_key is null or (object_key=? and object_digest=?))
        """,key,digest,work.task(),index,work.attempt(),key,digest)==1))) return false;
    // Fence the single object write. Network GET and decoding are already done. No credit lock here.
    return Boolean.TRUE.equals(tx.execute(ignored -> {
      if (!owns(work) || exists(work.task(),index)) return false;
      storage.put(key,new ByteArrayInputStream(image.bytes()),image.bytes().length,image.contentType());
      try (var input=storage.get(key)) {
        return digest.equals(GenerationTaskConsumer.sha256(input.readNBytes(image.bytes().length+1)));
      } catch (IOException invalid) { return false; }
    }));
  }

  private void finish(Work work,String error) {
    tx.executeWithoutResult(ignored -> {
      if (!owns(work)) return;
      db.update("""
          update generation_image_receipts set state=?,encrypted_result=case when ? then null else encrypted_result end,
            failure_code=coalesce(?,failure_code),lease=null,lease_until=null,revision=revision+1,updated_at=now(),
            retry_at=now()+case when auto_tries<2 then interval '1 minute' else interval '3 minutes' end
          where task_id=?
          """,error==null?"downloaded":"waiting",error==null,error,work.task());
      if (error==null) {
        schedule(work.task(),"now()");
      } else {
        db.update("update generation_tasks set failure_reason=?,updated_at=now() where id=?",
            "已收到图片链接，重取未完成："+ImageDownloadStatus.reason(error),work.task());
        schedule(work.task(),"case when d.auto_tries>=3 then r.deadline_at else least(d.retry_at,r.deadline_at) end");
      }
    });
  }
}
