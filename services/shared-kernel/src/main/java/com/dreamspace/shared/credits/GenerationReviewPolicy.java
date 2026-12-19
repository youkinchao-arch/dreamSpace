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

  public void apply(UUID taskId) {
    // This query is part of the same result transaction as the task/assets
    // transition.  Do not swallow a database failure here: if the policy cannot
    // be read, the transaction must roll back so the task remains recoverable
    // instead of becoming "reviewing" with permanently pending assets.
    Boolean required = jdbc.queryForObject(
        "select review_required from generation_review_policy where id=1 for share", Boolean.class);
    if (required == null || required) return;
    jdbc.update("update generation_assets set review_status='approved',reviewed_at=now() where task_id=? and review_status='pending'", taskId);
    settlement.settleReviewed(taskId);
  }
}
