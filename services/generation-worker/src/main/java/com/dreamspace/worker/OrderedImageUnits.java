package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.credits.GenerationReviewPolicy;
import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** One durable queue event, one leased unit per claim. The task lock always precedes its units. */
final class OrderedImageUnits {
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final ObjectStorage storage;
  private final GenerationSettlementService settlement;

  OrderedImageUnits(JdbcTemplate db,TransactionTemplate tx,ObjectStorage storage,GenerationSettlementService settlement) {
    this.db=db;
    this.tx=tx;
    this.storage=storage;
    this.settlement=settlement;
  }

  int next(UUID task,int count) {
    Integer index=db.queryForObject("""
        select min(unit_index) filter(where state='queued')
        from generation_image_units where task_id=?
        having count(*)=? and max(unit_index)=?-1 and bool_and(state in ('queued','stored','failed'))
        """, Integer.class,task,count,count);
    if (index==null) throw new IllegalStateException("Invalid image execution sequence");
    return index;
  }

  void start(UUID task,int index,int attempt,UUID lease) {
    require(db.update("""
        update generation_image_units set state='sending',lease=?,attempt_no=?,updated_at=now()
        where task_id=? and unit_index=? and (state='queued' or (state='sending' and lease=?))
        """,lease,attempt,task,index,lease));
  }

  void park(UUID task,UUID lease) {
    db.update("""
        update generation_image_units set state='queued',lease=null,updated_at=now()
        where task_id=? and lease=? and state='sending'
        """,task,lease);
  }

  boolean store(UUID task,UUID lease,int index,int attempt,String key,ImageProvider.Image image) throws IOException {
    String digest=GenerationTaskConsumer.sha256(image.bytes());
    Boolean owned=tx.execute(ignored -> {
      if (!owns(task,lease)) return false;
      require(db.update("""
          update generation_image_units set state='received',object_key=?,object_digest=?,updated_at=now()
          where task_id=? and unit_index=? and attempt_no=? and lease=? and state='sending'
          """,key,digest,task,index,attempt,lease));
      require(db.update("""
          update task_attempts set lifecycle_state='assets_persisting'
          where task_id=? and attempt_no=? and unit_index=? and lifecycle_state='response_received'
          """,task,attempt,index));
      return true;
    });
    if (!Boolean.TRUE.equals(owned)) return true;
    storage.put(key,new ByteArrayInputStream(image.bytes()),image.bytes().length,image.contentType());
    try (var stream=storage.get(key)) {
      if (!digest.equals(GenerationTaskConsumer.sha256(stream.readNBytes(image.bytes().length+1))))
        throw new IOException("Stored image digest mismatch");
    }
    return Boolean.TRUE.equals(tx.execute(ignored -> {
      if (!owns(task,lease)) return true;
      require(db.update("""
          insert into generation_assets(task_id,asset_index,object_key,content_type,pixel_width,pixel_height,byte_size)
          values(?,?,?,?,?,?,?)
          """,task,index,key,image.contentType(),image.width(),image.height(),image.bytes().length));
      require(db.update("""
          update generation_image_units set state='stored',lease=null,updated_at=now()
          where task_id=? and unit_index=? and attempt_no=? and lease=? and state='received'
          """,task,index,attempt,lease));
      require(db.update("""
          update task_attempts set lifecycle_state='assets_persisted',persistence_error=null
          where task_id=? and attempt_no=? and unit_index=? and lifecycle_state='assets_persisting'
          """,task,attempt,index));
      ImageResultReceipt.clear(db,task);
      return advance(task,null);
    }));
  }

  boolean fail(UUID task,UUID lease,boolean continueNext,String reason) {
    return Boolean.TRUE.equals(tx.execute(ignored -> {
      if (!owns(task,lease)) return true;
      int failed=db.update("""
          update generation_image_units set state='failed',lease=null,updated_at=now()
          where task_id=? and state='sending' and lease=?
          """,task,lease);
      if (continueNext) require(failed);
      else cancelRemaining(task);
      return advance(task,reason);
    }));
  }

  // Run under the parent lock in the same transaction as the transition to reconciliation_required.
  void stopUnknown(UUID task) {
    db.update("""
        update generation_image_units set state='unknown',lease=null,updated_at=now()
        where task_id=? and state in ('sending','received')
        """,task);
    cancelRemaining(task);
  }

  void stale(UUID task) {
    // A committed, explicit rejection is conclusive. No other interrupted send may be retried.
    int refused=db.update("""
        update generation_image_units u set state='failed',lease=null,updated_at=now()
        from task_attempts a where u.task_id=? and a.task_id=u.task_id and a.attempt_no=u.attempt_no
          and a.unit_index=u.unit_index and a.lifecycle_state='failed' and u.state='sending'
        """,task);
    if (refused==1 || !Boolean.TRUE.equals(db.queryForObject("""
        select exists(select 1 from generation_image_units where task_id=? and state in ('sending','received','unknown'))
        """,Boolean.class,task))) {
      cancelRemaining(task);
      advance(task,"任务中断，未发送的图片已取消");
      return;
    }
    stopUnknown(task);
    require(db.update("""
        update generation_tasks set status='reconciliation_required',claim_token=null,claimed_at=null,
          failure_reason='逐张制作中断，请核对本张受理与转存记录',updated_at=now() where id=? and status='running'
        """,task));
    GenerationReconciliationService.schedule(db,task,false);
  }

  private void cancelRemaining(UUID task) {
    db.update("update generation_image_units set state='cancelled',updated_at=now() where task_id=? and state='queued'",task);
  }

  private boolean owns(UUID task,UUID lease) {
    return !db.queryForList("select id from generation_tasks where id=? and claim_token=? and status='running' for update",
        task,lease).isEmpty();
  }

  /** A false return keeps the inbox and Redis message pending for the next capacity check. */
  private boolean advance(UUID task,String reason) {
    var totals=db.queryForMap("""
        select count(*) filter(where state='queued') pending,count(*) filter(where state='stored') stored,
               count(*) filter(where state in ('sending','received','unknown')) unresolved
        from generation_image_units where task_id=?
        """,task);
    if (((Number)totals.get("unresolved")).intValue()!=0) throw new IllegalStateException("Unresolved image unit");
    boolean more=((Number)totals.get("pending")).intValue()>0;
    boolean hasImages=((Number)totals.get("stored")).intValue()>0;
    if (!more && !hasImages) settlement.fail(task);
    require(db.update("""
        update generation_tasks set status=?,claim_token=null,claimed_at=null,
            failure_reason=coalesce(?,failure_reason),updated_at=now() where id=?
        """,more?"queued":hasImages?"reviewing":"failed",reason,task));
    if (!more && hasImages) new GenerationReviewPolicy(db,settlement).apply(task);
    return !more;
  }

  private static void require(int changed) {
    if (changed!=1) throw new IllegalStateException("Image execution evidence changed");
  }
}
