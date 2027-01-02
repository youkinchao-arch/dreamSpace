package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.credits.GenerationReviewPolicy;
import com.dreamspace.shared.images.ModelDraft;
import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.video.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.http.HttpRequest;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable one-action leases. No network I/O or media processing in the claim transaction. */
@Component
final class VideoWorker {
  private static final org.slf4j.Logger log=LoggerFactory.getLogger(VideoWorker.class);
  private static final int POLL_LIMIT=180, SAVE_LIMIT=4;
  private final ObjectMapper json;
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final ObjectStorage storage;
  private final VideoGateway gateway;
  private final VideoReadiness readiness;
  private final VideoMedia media;
  private final CredentialCipher cipher;
  private final GenerationSettlementService settlement;
  private final GenerationConcurrencyGate gate;
  private final Semaphore slots=new Semaphore(2);
  private final ExecutorService pool=Executors.newVirtualThreadPerTaskExecutor();

  VideoWorker(JdbcTemplate jdbc,ObjectMapper json,ObjectStorage storage,VideoGateway gateway,VideoReadiness readiness,
      VideoMedia media,@Value("${dream-space.admin.credential-encryption-key:}") String key,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previous,
      @Value("${CONCURRENCY_PER_USER:2}") int users,@Value("${CONCURRENCY_PER_NODE:8}") int nodes,
      @Value("${CONCURRENCY_PLATFORM:32}") int platform) {
    this.jdbc=jdbc; this.json=json; this.storage=storage; this.gateway=gateway; this.readiness=readiness; this.media=media;
    tx=new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    cipher=new CredentialCipher(key,previous);
    settlement=new GenerationSettlementService(jdbc);
    gate=new GenerationConcurrencyGate(jdbc,users,nodes,platform);
  }

  @jakarta.annotation.PreDestroy
  void stop() {pool.shutdownNow();}

  private record Job(UUID id,UUID lease,UUID node,String stage,String protocol,String base,int timeout,
                     String mode,String ratio,String resolution,int seconds,String upstream,int polls,
                     int saves,String result,OffsetDateTime expires,String receipt) {
    @Override public String toString() {return "VideoJob["+id+","+stage+"]";}
  }

  @Scheduled(fixedDelay=400)
  void dispatch() {
    while (!pool.isShutdown() && slots.tryAcquire()) {
      Job job;
      try { job=tx.execute(ignored->claim()); }
      catch (RuntimeException error) {slots.release(); throw error;}
      if (job==null) {slots.release();return;}
      pool.submit(()->{
        try {
          switch(job.stage()) {
            case "submitting" -> submit(job);
            case "polling" -> poll(job);
            case "saving" -> save(job);
            default -> throw new IllegalStateException();
          }
        } catch (Exception ex) {
          // Any uncommitted submission remains fenced; an expired submit lease cannot go back to queued.
          log.error("Video action {} for {} interrupted: {}",job.stage(),job.id(),ex.getClass().getSimpleName());
        } finally {slots.release();}
      });
    }
  }

  private static OffsetDateTime instant(Object value) {
    return value==null?null:((java.sql.Timestamp)value).toInstant().atOffset(ZoneOffset.UTC);
  }

  private Job claim() {
    var rows=jdbc.queryForList("""
        select j.task_id,j.node_id,j.stage,t.user_id,j.attempt,j.poll_count,j.storage_attempts,j.upstream_id,
               j.check_until<=now() as overdue,j.result_secret,j.result_expires_at,j.receipt::text,
               t.aspect_ratio,t.resolution,t.duration_seconds,t.video_parameters->>'mode' as mode,
               v.protocol,n.base_url,n.timeout_ms,n.revoked_at
        from video_jobs j join generation_tasks t on t.id=j.task_id
        join video_publication_nodes n on n.id=j.node_id
        join video_publication_versions v on (v.publication_id,v.version)=(j.publication_id,j.version)
        where j.next_run_at<=now() and (j.lease_until is null or j.lease_until<=now())
          and t.status in ('queued','running') and (
            ? or j.stage in ('submitting','polling')
            or (j.stage='saving' and j.receipt is null and j.result_expires_at<=now()))
        order by j.next_run_at,j.task_id limit 1 for update of j skip locked
        """,readiness.ready());
    if (rows.isEmpty()) return null;
    var row=rows.getFirst();
    UUID id=(UUID)row.get("task_id"), node=(UUID)row.get("node_id");
    String stage=(String)row.get("stage");
    int polls=(int)row.get("poll_count"), saves=(int)row.get("storage_attempts");
    if (row.get("revoked_at")!=null && !("saving".equals(stage) && row.get("receipt")!=null)) return manual(id,"节点凭据已撤销");
    if ("submitting".equals(stage)) return manual(id,"提交中断，受理结果未知");
    if ("polling".equals(stage) && (polls>=POLL_LIMIT || Boolean.TRUE.equals(row.get("overdue"))))
      return manual(id,"查单窗口已结束");
    if ("saving".equals(stage) && row.get("receipt")==null && !instant(row.get("result_expires_at")).toInstant().isAfter(Instant.now()))
      return manual(id,"成片下载地址已过期");
    if ("saving".equals(stage) && saves>=SAVE_LIMIT && row.get("receipt")==null) return manual(id,"转存重试已达上限");
    UUID lease=UUID.randomUUID();
    if ("queued".equals(stage)) {
      if (!gate.tryAdmitVideo(row.get("user_id"),node)) {
        jdbc.update("update video_jobs set next_run_at=now()+interval '2 seconds' where task_id=?",id);
        return null;
      }
      if (((Number)row.get("attempt")).intValue()>=2) return manual(id,"节点尝试已达上限");
      if (jdbc.update("""
          update generation_tasks set status='running',claim_token=?,claimed_at=now(),updated_at=now()
          where id=? and media_type='video' and status='queued'
          """,lease,id)!=1) throw new IllegalStateException("Invalid queued clip");
      stage="submitting";
    }
    int timeout=(int)row.get("timeout_ms");
    int leaseSeconds="saving".equals(stage)?600:Math.max(90,timeout/500+60);
    jdbc.update("""
        update video_jobs set stage=?,lease=?,lease_until=now()+?*interval '1 second',
          attempt=attempt+case when stage='queued' then 1 else 0 end,
          submitted_at=case when stage='queued' then now() else submitted_at end,
          last_polled_at=case when stage='polling' then now() else last_polled_at end,
          poll_count=poll_count+case when stage='polling' then 1 else 0 end,
          storage_attempts=storage_attempts+case when stage='saving' then 1 else 0 end,
          updated_at=now() where task_id=?
        """,stage,lease,leaseSeconds,id);
    event(id,"claim",null);
    return new Job(id,lease,node,stage,(String)row.get("protocol"),(String)row.get("base_url"),timeout,
        (String)row.get("mode"),(String)row.get("aspect_ratio"),(String)row.get("resolution"),
        ((Number)row.get("duration_seconds")).intValue(),(String)row.get("upstream_id"),polls+1,saves+1,
        (String)row.get("result_secret"),instant(row.get("result_expires_at")),(String)row.get("receipt"));
  }

  private void event(UUID id,String action,String reason) {
    jdbc.update("""
        insert into video_job_events(task_id,node_id,stage,action,actor,reason)
          select task_id,node_id,stage,?,'worker',? from video_jobs where task_id=?
        """,action,reason,id);
  }

  private Job manual(UUID id,String reason) {
    jdbc.update("""
        update video_jobs set stage='manual',issue=?,lease=null,lease_until=null,next_run_at=null,updated_at=now()
        where task_id=?
        """,reason,id);
    jdbc.update("""
        update generation_tasks set status='reconciliation_required',claim_token=null,claimed_at=null,
          updated_at=now(),failure_reason='视频订单待核对' where id=? and status in ('running','queued')
        """,id);
    event(id,"attention",reason);
    log.warn("Video {} requires reconciliation: {}",id,reason);
    return null;
  }

  private void fail(UUID id,String reason) {
    settlement.fail(id);
    jdbc.update("""
        update video_jobs set stage='failed',lease=null,lease_until=null,next_run_at=null,issue=?,updated_at=now()
        where task_id=?
        """,reason,id);
    jdbc.update("update generation_tasks set claim_token=null,claimed_at=null,failure_reason=? where id=?",reason,id);
    event(id,"release",reason);
  }

  private boolean owned(Job j,Runnable change) {
    return Boolean.TRUE.equals(tx.execute(ignore->{
      if (jdbc.queryForList("""
          select task_id from video_jobs where task_id=? and lease=? and node_id=? and stage=?
            and lease_until>now() for update
          """,j.id(),j.lease(),j.node(),j.stage()).isEmpty()) return false;
      change.run();
      return true;
    }));
  }

  private VideoGateway.Node node(Job j) {
    var keys=jdbc.queryForList("""
        select n.encrypted_secret from video_publication_nodes n join video_jobs j on n.id=j.node_id
        where j.task_id=? and j.lease=? and j.lease_until>now() and j.stage=? and n.id=? and n.revoked_at is null
        """,String.class,j.id(),j.lease(),j.stage(),j.node());
    return keys.size()!=1?null:new VideoGateway.Node(j.base(),j.protocol(),j.timeout(),cipher.decrypt(keys.getFirst()));
  }

  private VideoGateway.Request request(Job j) throws IOException {
    var order=jdbc.queryForMap("""
        select t.prompt,t.reference_count,t.video_parameters->>'role' role,
          (t.video_parameters->'materials')::text materials,
          p.code,p.version,p.binding::text binding,p.definition::text definition,
          (select m::text from jsonb_array_elements(d.configuration->'modes') m where m->>'id'=?) as choice
        from generation_tasks t join video_publication_versions v
          on (v.publication_id,v.version)=(t.video_publication_id,t.video_publication_version)
        join model_draft_versions d on (d.draft_id,d.version)=(v.draft_id,v.draft_version)
        join model_drafts draft on draft.id=d.draft_id
        join model_presets p on (p.code,p.version)=(draft.preset_code,draft.preset_version) and p.media='video'
        where t.id=? and t.status='running' and t.media_type='video'
        """,j.mode(),j.id());
    var preset=new ModelDraft.Preset((String)order.get("code"),(int)order.get("version"),"video","",
        json.readValue((String)order.get("definition"),ModelDraft.Definition.class),0,
        order.get("binding")==null?null:json.readValue((String)order.get("binding"),ModelDraft.Binding.class),0,false,0);
    var profile=preset.videoCapability();
    if (profile==null || !profile.protocol().equals(j.protocol()) || !profile.models().containsKey(j.mode()))
      throw new IOException("Video preset mismatch");
    var ref=VideoReference.of(json.readValue((String)order.get("choice"),ModelDraft.Choice.class));
    int expected=((Number)order.get("reference_count")).intValue();
    if (expected!=(ref==null?0:1) || !Objects.equals(order.get("role"),VideoProfile.role(j.mode())))
      throw new IOException("Reference mismatch");
    String data=null;
    if (ref!=null) {
      var upload=jdbc.queryForMap("""
          select u.content_type,u.byte_size,u.object_key,u.sha256 from generation_tasks t
          join generation_task_references b on b.task_id=t.id and b.user_id=t.user_id and b.position=1
          join generation_reference_uploads u on u.id=b.upload_id and u.user_id=t.user_id
          where t.id=? and u.reference_key=t.reference_object_key and u.deleted_at is null
            and (u.expires_at is null or u.expires_at>now())
          """,j.id());
      long size=((Number)upload.get("byte_size")).longValue();
      if (size<1 || size>ref.maxBytes()) throw new IOException("Invalid reference length");
      byte[] bytes;
      try (var in=storage.get((String)upload.get("object_key"))) {bytes=in.readNBytes((int)size+1);}
      if (bytes.length!=size || !GenerationTaskConsumer.sha256(bytes).equals(upload.get("sha256")))
        throw new IOException("Reference contents changed");
      var info=ref.oriented(bytes);
      if (!info.contentType().equals(upload.get("content_type"))
          || !ref.ratio(info.contentType(),info.width(),info.height(),size).equals(j.ratio()))
        throw new IOException("Reference metadata changed");
      data="data:"+info.contentType()+";base64,"+Base64.getEncoder().encodeToString(bytes);
    }
    String prompt=(String)order.get("prompt");
    var counts=order.get("materials")==null?null:
        json.readValue((String)order.get("materials"),VideoMaterials.Counts.class);
    var materials=new VideoDispatchMaterials(jdbc,storage,cipher).prepare(j.id(),j.lease(),
        "text".equals(j.mode())?profile.materials():null,counts,prompt);
    return new VideoGateway.Request(j.mode(),prompt,j.ratio(),j.resolution(),j.seconds(),data,profile.models().get(j.mode()),materials);
  }

  private void submit(Job job) {
    UUID id=job.id();
    if (VideoProfile.H3.equals(job.protocol())) {
      try {media.probeH3Tools();}
      catch (IOException | RuntimeException unavailable) {
        owned(job,()->fail(id,"H3 媒体工具或临时空间不足，未提交至渠道"));
        return;
      }
    }
    VideoGateway.Node node;
    HttpRequest http;
    try {
      var input=request(job);
      node=node(job);
      if (node==null) return;
      http=gateway.submit(node,input);
    } catch (IOException | RuntimeException invalid) {
      owned(job,()->fail(id,"提交前素材或节点校验失败")); return;
    }
    VideoGateway.Reply result;
    try {
      if (node(job)==null) return;
      result=gateway.send(node,http);
    } catch (Exception lost) {
      if (lost instanceof InterruptedException) Thread.currentThread().interrupt();
      owned(job,()->manual(id,"渠道受理回执丢失")); return;
    }
    try {
      boolean current=owned(job,()->{
        switch(result.state()) {
          case ACCEPTED -> accepted(job,result.id());
          case DECLINED -> fail(id,"渠道明确未受理");
          case BUSY -> failover(job);
          default -> manual(id,"渠道是否受理尚不明确");
        }
      });
      if (!current) late(job);
    } catch (DuplicateKeyException conflict) {owned(job,()->manual(id,"渠道任务号与其他受理记录重复"));}
  }

  private void late(Job job) {
    jdbc.update("""
        insert into video_job_events(task_id,node_id,stage,action,actor,reason)
          select task_id,?,stage,'late','worker','已隔离失效租约的响应' from video_jobs where task_id=?
        """,job.node(),job.id());
  }

  private void accepted(Job job,String upstream) {
    String channel=GenerationTaskConsumer.sha256((job.protocol()+"\n"+job.base()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    jdbc.update("""
        update video_jobs set channel_digest=?,upstream_id=?,accepted_at=now(),check_until=now()+interval '2 hours',
          stage='polling',next_run_at=now()+?*interval '1 second',lease=null,lease_until=null,updated_at=now()
        where task_id=?
        """,channel,upstream,VideoProfile.protocol(job.protocol()).videoTasks()?8:2,job.id());
    event(job.id(),"accepted",null);
  }

  private void failover(Job j) {
    var backups=jdbc.queryForList("""
        select b.id from video_publication_nodes n join video_publication_nodes b
          on (n.publication_id,n.version)=(b.publication_id,b.version)
        where n.id=? and n.role='primary' and b.role='backup' and b.revoked_at is null
        """,UUID.class,j.node());
    if (backups.isEmpty()) {fail(j.id(),"节点繁忙且明确未受理");return;}
    event(j.id(),"unaccepted","主节点明确未受理，切换同版本备用节点");
    jdbc.update("""
        update video_jobs set stage='queued',node_id=?,next_run_at=now(),lease=null,lease_until=null,
          updated_at=now() where task_id=?
        """,backups.getFirst(),j.id());
    jdbc.update("update generation_tasks set status='queued',claim_token=null,claimed_at=null,updated_at=now() where id=?",j.id());
  }

  private void poll(Job job) {
    VideoGateway.Reply result;
    try {
      var node=node(job);
      if (node==null) return;
      result=gateway.poll(node,job.upstream());
    } catch (Exception failure) {
      if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
      owned(job,()->retryPoll(job,"暂未取得查单结果"));return;
    }
    if (!owned(job,()->{
      switch (result.state()) {
        case RUNNING -> retryPoll(job,null);
        case FAILED -> fail(job.id(),"渠道确认制作失败");
        case INVALID -> manual(job.id(),"成片地址、数量或有效期不符合协议");
        case LOCATED -> {
          boolean near=result.expiresAt().isBefore(Instant.now().plusSeconds(120));
          jdbc.update("""
              update video_jobs set stage='saving',next_run_at=now(),result_secret=?,result_expires_at=?,
                issue=?,lease=null,lease_until=null,updated_at=now() where task_id=?
              """,cipher.encrypt(result.url()),result.expiresAt().atOffset(ZoneOffset.UTC),near?"成片地址即将失效":null,job.id());
          if (near) log.warn("Video {} result approaching expiry",job.id());
          event(job.id(),"located",near?"成片地址即将失效":null);
        }
        default -> retryPoll(job,"查单回执无法确认");
      }
    })) late(job);
  }

  private void retryPoll(Job j,String reason) {
    if (j.polls()>=POLL_LIMIT) {manual(j.id(),"超过渠道查单上限");return;}
    boolean tasks=VideoProfile.protocol(j.protocol()).videoTasks();
    int delay=tasks && reason==null?8:Math.min(45,(tasks?16:3)<<Math.min(4,j.polls()-1));
    jdbc.update("""
        update video_jobs set lease=null,lease_until=null,next_run_at=least(check_until,now()+?*interval '1 second'),
          issue=?,updated_at=now() where task_id=?
        """,delay,reason,j.id());
    event(j.id(),"wait",reason);
  }

  private void save(Job j) {
    String step="私有成片回执读取失败";
    try {
      VideoReceipt receipt=j.receipt()==null?null:json.readValue(j.receipt(),VideoReceipt.class);
      if (receipt!=null && receipt.complete(storage)) {
        step="成片入库、审核策略或结算处理失败";
        if(!owned(j,()->review(j,receipt))) late(j);
        return;
      }
      if (!readiness.ready()) {
        // Capability changed between claim and execution. Yield to a healthy peer without spending a retry.
        owned(j,()->jdbc.update("""
            update video_jobs set lease=null,lease_until=null,next_run_at=now()+interval '2 seconds',
              storage_attempts=storage_attempts-1,issue='等待可用媒体处理节点',updated_at=now() where task_id=?
            """,j.id()));
        return;
      }
      step="视频临时目录或可用空间不足";
      try (var ws=media.workspace()) {
        step="原单成片下载或恢复失败";
        if (!restore(j,receipt,ws)) return;
        var info=media.inspect(ws,j.protocol(),j.ratio(),j.resolution(),j.seconds());
        step="成片校验回执写入失败";
        String prefix="generation-video/"+j.id()+"/";
        var next=new VideoReceipt(prefix+"clip.mp4",prefix+"cover.jpg",Files.size(ws.video()),Files.size(ws.cover()),
            VideoReceipt.hash(ws.video()),VideoReceipt.hash(ws.cover()),info.width(),info.height(),info.durationMs(),info.audioCodec());
        if (receipt!=null && !receipt.sha256().equals(next.sha256())) {
          owned(j,()->manual(j.id(),"重试所得成片与原回执不一致"));return;
        }
        String value=json.writeValueAsString(next);
        if (!owned(j,()->{
          jdbc.update("update video_jobs set receipt=?::jsonb,updated_at=now() where task_id=?",value,j.id());
          event(j.id(),"inspected",info.adjustment());
        })) return;
        step="私有成片或封面写入失败";
        storage.putFile(next.videoKey(),ws.video(),"video/mp4",next.sha256());
        storage.putFile(next.coverKey(),ws.cover(),"image/jpeg",next.coverHash());
        step="私有成片或封面回读校验失败";
        if (!next.complete(storage)) throw new IOException("Read-back mismatch");
        step="成片入库、审核策略或结算处理失败";
        if (!owned(j,()->review(j,next))) late(j);
      }
    } catch (Exception failure) {
      if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
      String reason=failure instanceof VideoMedia.InvalidMedia known ? known.getMessage() : step;
      owned(j,()->retrySave(j,reason));
    }
  }

  private boolean restore(Job j,VideoReceipt receipt,VideoMedia.Workspace ws) throws IOException,InterruptedException {
    if (receipt!=null) {
      try (var out=Files.newOutputStream(ws.video())) {
        if (receipt.matches(storage,false,out)) return true;
      }
      Files.deleteIfExists(ws.video());
    }
    if (!j.expires().toInstant().isAfter(Instant.now())) {
      owned(j,()->manual(j.id(),"成片下载地址已过期"));return false;
    }
    var channel=node(j);
    if (channel==null) {
      owned(j,()->manual(j.id(),"节点不可用，存储尚未完整"));return false;
    }
    gateway.download(channel,j.upstream(),cipher.decrypt(j.result()),ws.video());
    return true;
  }

  private void retrySave(Job j,String reason) {
    boolean near=j.expires().toInstant().isBefore(Instant.now().plusSeconds(120));
    if (j.saves()>=SAVE_LIMIT || near && j.receipt()==null) {
      manual(j.id(),near?reason+"，转存窗口即将结束":reason);return;
    }
    int delay=3<<Math.min(3,j.saves()-1);
    jdbc.update("""
        update video_jobs set lease=null,lease_until=null,next_run_at=now()+?*interval '1 second',
          issue=?,updated_at=now() where task_id=?
        """,delay,reason,j.id());
    event(j.id(),"retry_storage",reason);
  }

  private void review(Job j,VideoReceipt r) {
    jdbc.update("""
        insert into generation_assets(task_id,asset_index,media_type,object_key,cover_key,byte_size,cover_size,
          content_type,pixel_width,pixel_height,duration_ms,video_codec,audio_codec)
        values (?,0,'video',?,?,?,?,'video/mp4',?,?,?,'h264',?)
        """,j.id(),r.videoKey(),r.coverKey(),r.size(),r.coverSize(),r.width(),r.height(),r.durationMs(),r.audioCodec());
    if (jdbc.update("""
        update generation_tasks set status='reviewing',claim_token=null,claimed_at=null,failure_reason=null,updated_at=now()
        where id=? and status='running' and media_type='video'
        """,j.id())!=1) throw new IllegalStateException("Lost task");
    jdbc.update("""
        update video_jobs set stage='reviewing',issue=null,lease=null,lease_until=null,next_run_at=null,
          result_secret=null,updated_at=now() where task_id=?
        """,j.id());
    event(j.id(),"stored",null);
    new GenerationReviewPolicy(jdbc,settlement).applyStoredVideo(j.id());
  }
}
