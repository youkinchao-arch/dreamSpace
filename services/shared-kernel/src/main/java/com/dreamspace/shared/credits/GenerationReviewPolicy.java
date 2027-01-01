package com.dreamspace.shared.credits;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Called inside the result transaction, after the task enters reviewing. */
public class GenerationReviewPolicy {
  private final JdbcTemplate jdbc;
  private final GenerationSettlementService settlement;

  public GenerationReviewPolicy(JdbcTemplate jdbc, GenerationSettlementService settlement) {
    this.jdbc = jdbc;
    this.settlement = settlement;
  }

  private boolean requiresManualReview() {
    // This query is part of the same result transaction as the task/assets
    // transition.  Do not swallow a database failure here: if the policy cannot
    // be read, the transaction must roll back so the task remains recoverable
    // instead of becoming "reviewing" with permanently pending assets.
    Boolean required = jdbc.queryForObject(
        "select review_required from generation_review_policy where id=1 for share", Boolean.class);
    return !Boolean.FALSE.equals(required);
  }

  public void apply(UUID taskId) {
    if (requiresManualReview()) return;
    jdbc.update("update generation_assets set review_status='approved',reviewed_at=now() where task_id=? and media_type='image' and review_status='pending'", taskId);
    settlement.settleReviewed(taskId);
  }

  /** Only the fenced Worker calls this, after verifying both private objects against the receipt. */
  public void applyStoredVideo(UUID taskId) {
    if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
      throw new IllegalStateException("Video review must be part of the storage transaction");
    if (requiresManualReview()) return;
    int approved=jdbc.update("""
        update generation_assets a set review_status='approved',reviewed_at=now()
        from generation_tasks t join video_jobs j on j.task_id=t.id
        where t.id=? and t.media_type='video' and t.status='reviewing' and j.stage='reviewing'
          and a.task_id=t.id and a.media_type='video' and a.review_status='pending' and a.storage_deleted_at is null
          and j.receipt->>'videoKey'=a.object_key and j.receipt->>'coverKey'=a.cover_key
        """,taskId);
    if (approved!=1 || jdbc.update("update video_jobs set stage='approved',updated_at=now() where task_id=? and stage='reviewing'",taskId)!=1)
      throw new IllegalStateException("Incomplete video review");
    jdbc.update("""
        insert into video_job_events(task_id,node_id,stage,action,actor,reason)
          select task_id,node_id,stage,'auto_approve','worker','人工审核已关闭，成片和封面已回读核验'
          from video_jobs where task_id=?
        """,taskId);
    settlement.settleReviewed(taskId);
  }
}
