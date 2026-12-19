package com.dreamspace.shared.storage;

import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Shared, reference-aware physical deletion. Parent task lock also guards inspiration publication. */
public class GenerationAssetLifecycle {
  private static final Logger log = LoggerFactory.getLogger(GenerationAssetLifecycle.class);
  private final JdbcTemplate jdbc;
  private final ObjectStorage storage;
  private final TransactionTemplate transaction;

  public GenerationAssetLifecycle(JdbcTemplate jdbc, ObjectStorage storage) {
    this.jdbc = jdbc;
    this.storage = storage;
    transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  /** Called inside the deletion transaction, after locking the parent task. */
  public void requestTask(UUID task) {
    jdbc.update("update generation_tasks set storage_cleanup_requested_at=coalesce(storage_cleanup_requested_at,now()) where id=?", task);
    afterCommit(task);
  }

  public void requestAsset(UUID task, UUID asset) {
    jdbc.update("update generation_assets set cleanup_requested_at=coalesce(cleanup_requested_at,now()) where id=?", asset);
    afterCommit(task);
  }

  private void afterCommit(UUID task) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override public void afterCommit() { safelyClean(task); }
      });
    } else safelyClean(task);
  }

  /** Also discovers late worker results, but never opts historical deletions into cleanup. */
  @Scheduled(fixedDelayString="${dream-space.storage.cleanup-delay-ms:2000}")
  public void retry() {
    List<UUID> tasks = jdbc.query("""
        select distinct t.id from generation_tasks t join generation_assets a on a.task_id=t.id
        where t.deleted_at is not null
          and t.status in ('succeeded','partially_succeeded','failed','rejected','cancelled')
          and (t.storage_cleanup_requested_at is not null or a.cleanup_requested_at is not null)
          and a.storage_deleted_at is null
          and (a.cleanup_next_attempt_at is null or a.cleanup_next_attempt_at<=now())
          and not exists(select 1 from inspiration_items i where i.asset_id=a.id)
        order by t.id limit 50
        """, (rs,row)->rs.getObject(1,UUID.class));
    tasks.forEach(this::safelyClean);
    retryReferenceUploads();
  }

  private void safelyClean(UUID task) {
    try { clean(task); }
    catch (RuntimeException e) { log.error("Asset cleanup transaction failed for task {} ({})", task, e.getClass().getSimpleName()); }
  }

  public void clean(UUID task) {
    transaction.executeWithoutResult(ignored -> {
      var parents = jdbc.queryForList("""
          select id from generation_tasks where id=? and deleted_at is not null
            and status in ('succeeded','partially_succeeded','failed','rejected','cancelled') for update
          """, task);
      if (parents.isEmpty()) return;
      var assets = jdbc.queryForList("""
          select a.id,a.object_key from generation_assets a join generation_tasks t on t.id=a.task_id
          where a.task_id=? and a.storage_deleted_at is null
            and (t.storage_cleanup_requested_at is not null or a.cleanup_requested_at is not null)
            and (a.cleanup_next_attempt_at is null or a.cleanup_next_attempt_at<=now())
            and not exists(select 1 from inspiration_items i where i.asset_id=a.id)
          order by a.asset_index
          """, task);
      for (var asset : assets) {
        try {
          storage.delete((String)asset.get("object_key"));
          jdbc.update("""
              update generation_assets set storage_deleted_at=now(),cleanup_attempts=cleanup_attempts+1,
                cleanup_last_error=null,cleanup_next_attempt_at=null where id=?
              """, asset.get("id"));
        } catch (RuntimeException e) {
          jdbc.update("""
              update generation_assets set cleanup_attempts=cleanup_attempts+1,
                cleanup_last_error=?,cleanup_next_attempt_at=now()+interval '10 seconds' where id=?
              """, "存储删除失败："+e.getClass().getSimpleName(),asset.get("id"));
          log.warn("Asset {} cleanup failed; persisted for retry",asset.get("id"));
        }
      }
      cleanReferencesForTask(task);
    });
  }

  private void retryReferenceUploads() {
    List<UUID> references = jdbc.query("""
        select r.id from generation_reference_uploads r
        where r.deleted_at is null
          and (r.cleanup_next_attempt_at is null or r.cleanup_next_attempt_at<=now())
          and not exists(select 1 from generation_tasks active where active.reference_object_key=r.reference_key and active.deleted_at is null)
          and (r.expires_at is not null and r.expires_at<=now()
            or exists(select 1 from generation_tasks removed where removed.reference_object_key=r.reference_key
              and removed.deleted_at is not null and removed.storage_cleanup_requested_at is not null
              and removed.status in ('succeeded','partially_succeeded','failed','rejected','cancelled')))
        order by r.created_at limit 50
        """,(rs,row)->rs.getObject(1,UUID.class));
    for(UUID id:references) cleanReference(id);
  }

  private void cleanReferencesForTask(UUID task) {
    List<UUID> references=jdbc.query("""
        select r.id from generation_reference_uploads r
        join generation_tasks t on t.reference_object_key=r.reference_key
        where t.id=? and t.deleted_at is not null and t.storage_cleanup_requested_at is not null
          and t.status in ('succeeded','partially_succeeded','failed','rejected','cancelled')
          and not exists(select 1 from generation_tasks active where active.reference_object_key=r.reference_key and active.deleted_at is null)
          and r.deleted_at is null
        """,(rs,row)->rs.getObject(1,UUID.class),task);
    references.forEach(this::cleanReference);
  }

  private void cleanReference(UUID id) {
    try {
      transaction.executeWithoutResult(ignored -> {
        var rows=jdbc.queryForList("select id,object_key from generation_reference_uploads where id=? and deleted_at is null and (cleanup_next_attempt_at is null or cleanup_next_attempt_at<=now()) for update",id);
        if(rows.isEmpty())return;
        var row=rows.getFirst();
        try {
          storage.delete((String)row.get("object_key"));
          jdbc.update("update generation_reference_uploads set deleted_at=now(),cleanup_attempts=cleanup_attempts+1,cleanup_last_error=null,cleanup_next_attempt_at=null where id=?",id);
        } catch(RuntimeException failure) {
          jdbc.update("update generation_reference_uploads set cleanup_attempts=cleanup_attempts+1,cleanup_last_error=?,cleanup_next_attempt_at=now()+interval '10 seconds' where id=?",
              "存储删除失败："+failure.getClass().getSimpleName(),id);
          log.warn("Reference image {} cleanup failed; persisted for retry",id);
        }
      });
    } catch(RuntimeException failure) { log.error("Reference image cleanup transaction failed for {} ({})",id,failure.getClass().getSimpleName()); }
  }
}
