package com.dreamspace.shared.credits;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Finalizes task, account and FIFO ledger atomically. Never calls an upstream API. */
public class GenerationSettlementService {
  private static final List<String> TERMINAL =
      List.of("succeeded", "partially_succeeded", "failed", "rejected", "cancelled");
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;

  public GenerationSettlementService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
    transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
  }

  public void settleReviewed(UUID taskId) {
    transaction.executeWithoutResult(ignored -> {
      Task task = lock(taskId);
      if (TERMINAL.contains(task.status())) return;
      if (!"reviewing".equals(task.status())) throw new IllegalStateException("Task is not ready for result review");
      if (count(taskId, "pending") != 0) return;
      long approved = count(taskId, "approved");
      long total = approved + count(taskId, "rejected");
      if (total == 0 || total > task.imageCount()
          || task.reserved() != Math.multiplyExact((long) task.imageCount(), task.imageCostPoints())) {
        throw new IllegalStateException("Task result or reservation is inconsistent");
      }
      String status = approved == 0 ? "rejected"
          : approved == task.imageCount() ? "succeeded" : "partially_succeeded";
      settle(taskId, task, Math.multiplyExact(approved, task.imageCostPoints()), status);
    });
  }

  /** A failed provider task with no persisted results releases the reservation exactly once. */
  public void fail(UUID taskId) {
    transaction.executeWithoutResult(ignored -> {
      Task task = lock(taskId);
      if (TERMINAL.contains(task.status())) return;
      if (!List.of("queued", "running").contains(task.status())
          || jdbc.queryForObject("select count(*) from generation_assets where task_id=?", Long.class, taskId) != 0) {
        throw new IllegalStateException("Cannot discard results through provider failure settlement");
      }
      settle(taskId, task, 0, "failed");
    });
  }

  /** Called only from a fenced reconciliation transaction, after checking stored objects. */
  void releaseUnconfirmed(UUID taskId) {
    Task task = lock(taskId);
    if (!"reconciliation_required".equals(task.status())
        || jdbc.queryForObject("select count(*) from generation_assets where task_id=?", Long.class, taskId) != 0)
      throw new IllegalStateException("Cannot release a task with results or a different state");
    settle(taskId, task, 0, "failed");
  }

  /** Must be called in the operator's transaction, after checking storage and recording evidence. */
  public void releaseVideo(UUID id) {
    if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
        || !Boolean.TRUE.equals(jdbc.queryForObject("""
          select exists(select from video_jobs j join video_job_events e on e.task_id=j.task_id
            where j.task_id=? and j.stage='manual' and e.action='confirm_failed'
              and nullif(trim(e.evidence),'') is not null and nullif(trim(e.reason),'') is not null)
          """,Boolean.class,id))) throw new IllegalStateException("Missing manual review");
    releaseUnconfirmed(id);
  }

  private Task lock(UUID id) {
    return jdbc.queryForObject("""
        select user_id,status,coalesce(image_count,clip_count),reserved_points,coalesce(image_cost_points,reserved_points)
        from generation_tasks where id=? for update
        """, (rs, row) -> new Task(rs.getObject(1, UUID.class), rs.getString(2), rs.getInt(3), rs.getLong(4), rs.getInt(5)), id);
  }

  private long count(UUID id, String status) {
    return jdbc.queryForObject("select count(*) from generation_assets where task_id=? and review_status=?",
        Long.class, id, status);
  }

  private void settle(UUID id, Task task, long charge, String status) {
    long frozen = jdbc.queryForObject("select frozen_points from credit_accounts where user_id=? for update",
        Long.class, task.userId());
    long expectedReservation = Math.multiplyExact((long) task.imageCount(), task.imageCostPoints());
    if (task.reserved() <= 0 || task.reserved() != expectedReservation || charge < 0
        || charge > task.reserved() || frozen < task.reserved()) {
      throw new IllegalStateException("Credit account does not cover the task reservation");
    }
    List<Allocation> reserved = jdbc.query("""
        select ca.grant_id,ca.points from credit_allocations ca
        join credit_transactions ct on ct.id=ca.transaction_id
        join credit_grants g on g.id=ca.grant_id
        where ct.task_id=? and ct.type='reserve' and ct.user_id=? and g.user_id=?
        order by g.created_at,g.id
        """, (rs, row) -> new Allocation(rs.getObject(1, UUID.class), rs.getLong(2)), id, task.userId(), task.userId());
    if (reserved.stream().mapToLong(Allocation::points).sum() != task.reserved()) {
      throw new IllegalStateException("Reservation allocations do not reconcile");
    }
    long release = task.reserved() - charge;
    UUID chargeId = record(task.userId(), id, "charge", charge);
    UUID releaseId = record(task.userId(), id, "release", release);
    long remaining = charge;
    for (Allocation allocation : reserved) {
      long consumed = Math.min(remaining, allocation.points());
      if (consumed > 0) {
        int changed = jdbc.update("""
            update credit_grants set consumed_points=consumed_points+?
            where id=? and consumed_points+? <= granted_points
            """, consumed, allocation.grantId(), consumed);
        if (changed != 1) throw new IllegalStateException("Grant cannot cover reserved points");
        changed = jdbc.update("""
            update subscriptions set used_points=used_points+?
            where id=(select subscription_id from credit_grants where id=? and subscription_id is not null)
              and used_points+? <= granted_points
            """, consumed, allocation.grantId(), consumed);
        boolean subscriptionGrant = Boolean.TRUE.equals(jdbc.queryForObject(
            "select subscription_id is not null from credit_grants where id=?", Boolean.class, allocation.grantId()));
        if (subscriptionGrant && changed != 1) throw new IllegalStateException("Subscription cannot cover reserved points");
        allocate(chargeId, allocation.grantId(), consumed);
      }
      allocate(releaseId, allocation.grantId(), allocation.points() - consumed);
      remaining -= consumed;
    }
    jdbc.update("""
        update credit_accounts set available_points=available_points+?,frozen_points=frozen_points-?,updated_at=now()
        where user_id=?
        """, release, task.reserved(), task.userId());
    jdbc.update("update generation_tasks set charged_points=?,status=?,updated_at=now() where id=?", charge, status, id);
  }

  private UUID record(UUID user, UUID task, String type, long points) {
    if (points == 0) return null;
    // A duplicate on a nonterminal task is corruption: roll back; never overwrite historical evidence.
    return jdbc.queryForObject("""
        insert into credit_transactions(user_id,task_id,type,points,idempotency_key) values (?,?,?,?,?) returning id
        """, UUID.class, user, task, type, points, "task:" + task + ":" + type);
  }

  private void allocate(UUID transaction, UUID grant, long points) {
    if (points > 0) jdbc.update("insert into credit_allocations(transaction_id,grant_id,points) values(?,?,?)",
        transaction, grant, points);
  }

  private record Task(UUID userId, String status, int imageCount, long reserved, int imageCostPoints) {}
  private record Allocation(UUID grantId, long points) {}
}
