package com.dreamspace.worker;

import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.tags.TagAnalysisClient;
import com.dreamspace.shared.tags.TagAnalysisProtocol;
import jakarta.annotation.PreDestroy;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Consumes committed review results, never runs in the generation or settlement transaction. */
@Component
public final class TagAnalysisJob {
  private static final Logger log = LoggerFactory.getLogger(TagAnalysisJob.class);
  private static final String ELIGIBLE = """
      t.media_type='image' and not t.is_private and t.deleted_at is null and t.created_at >= s.updated_at
      and not exists (select 1 from generation_privacy_audits p where p.task_id=t.id)
      and t.status in ('succeeded','partially_succeeded')
      and exists (select 1 from generation_assets a where a.task_id=t.id
        and a.review_status='approved' and a.storage_deleted_at is null)
      """;
  private final JdbcTemplate jdbc;
  private final TagAnalysisClient client;
  private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
  private final Semaphore slot = new Semaphore(1);
  private Instant scanFrom = Instant.EPOCH;
  private Instant nextSweep = Instant.EPOCH;

  public TagAnalysisJob(JdbcTemplate jdbc,
      @Value("${dream-space.admin.credential-encryption-key:}") String secret,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previous) {
    this.jdbc = jdbc;
    this.client = new TagAnalysisClient(new CredentialCipher(secret, previous));
  }

  @Scheduled(fixedDelay = 1500)
  public void poll() {
    if (pool.isShutdown() || !slot.tryAcquire()) return;
    pool.execute(() -> {
      try {
        process();
      } catch (RuntimeException failed) {
        // SQL and HTTP exception text may include input. Only log the failure class.
        log.warn("Tag analysis deferred ({})", failed.getClass().getSimpleName());
      } finally {
        slot.release();
      }
    });
  }

  @PreDestroy
  void close() { pool.shutdownNow(); }

  void process() {
    var now = jdbc.query("""
        select clock_timestamp() from system_tag_analysis_settings
        where id=1 and enabled
        """, (rs, row) -> rs.getTimestamp(1).toInstant());
    if (now.isEmpty()) return;
    enqueue(now.getFirst());
    // Keep a backlog moving without occupying the shared scheduler or generation slots.
    for (int i = 0; i < 8 && !Thread.currentThread().isInterrupted(); i++) {
      Claim claim = claim();
      if (claim == null) break;
      analyze(claim);
    }
  }

  private void enqueue(Instant now) {
    // Use the indexed lifecycle stream. Overlap scans for late commits, and sweep once an hour
    // (or on restart) for very long transactions. The current switch epoch is the hard lower bound.
    if (!now.isBefore(nextSweep)) {
      scanFrom = Instant.EPOCH;
      nextSweep = now.plusSeconds(3600);
    }
    int added = jdbc.update("""
        insert into generation_tag_analyses(task_id,settings_version)
        select t.id,s.version from system_tag_analysis_settings s
        join generation_task_lifecycle_events e on e.occurred_at >= greatest(s.updated_at,?::timestamptz)
        join generation_tasks t on t.id=e.task_id
        where s.id=1 and s.enabled and e.to_status in ('succeeded','partially_succeeded')
          and not exists (select 1 from generation_tag_analyses j where j.task_id=t.id)
          and
        """ + ELIGIBLE + """
        order by e.occurred_at,e.task_id limit 64 on conflict (task_id) do nothing
        """, Timestamp.from(scanFrom));
    if (added < 64) scanFrom = now.minusSeconds(60);
  }

  private record Claim(UUID task, UUID token, int attempt, int maxRetries) {}

  private Claim claim() {
    UUID token = UUID.randomUUID();
    var result = jdbc.query("""
        with picked as (
          select j.task_id,m.id,m.version,m.timeout_ms,m.max_retries,s.enabled,s.version as epoch
          from generation_tag_analyses j
          join system_tag_analysis_settings s on s.id=1
          left join ai_tag_model_configs m on m.status='active' and m.protocol in ('openai_chat','openai_responses')
          where j.status in ('pending','running') and j.due_at <= now()
          order by j.due_at,j.task_id limit 1 for update of j skip locked
        )
        update generation_tag_analyses j
        set status=case when not p.enabled or p.epoch<>j.settings_version or p.id is null then 'skipped'
                        when j.attempts>p.max_retries then 'failed' else 'running' end,
            claim_token=case when p.enabled and p.epoch=j.settings_version and j.attempts<=p.max_retries then ?::uuid end,
            model_id=p.id,model_version=p.version,attempts=j.attempts+
              case when p.enabled and p.epoch=j.settings_version and j.attempts<=p.max_retries then 1 else 0 end,
            due_at=now()+interval '30 seconds'+coalesce(p.timeout_ms,0)*interval '1 millisecond',
            failure_code=case when j.status='running' then 'LEASE_EXPIRED' end, updated_at=now()
        from picked p where j.task_id=p.task_id
        returning j.task_id,j.claim_token,j.attempts,p.max_retries
        """, (rs,n) -> new Claim(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getInt(3),rs.getInt(4)), token);
    return result.isEmpty() ? null : result.getFirst();
  }

  private void analyze(Claim claim) {
    if (claim.token() == null) return;
    // Recheck the live switch, model version and visibility immediately before sending any text.
    var inputs = jdbc.queryForList("""
        select t.prompt,m.protocol,m.base_url,m.provider_model_id,m.encrypted_api_key,m.timeout_ms
        from generation_tag_analyses j join generation_tasks t on t.id=j.task_id
        join system_tag_analysis_settings s on s.id=1 and s.enabled and s.version=j.settings_version
        join ai_tag_model_configs m on m.id=j.model_id and m.version=j.model_version
          and m.status='active' and m.protocol in ('openai_chat','openai_responses')
        where j.task_id=? and j.claim_token=? and j.due_at>now() and
        """ + ELIGIBLE, claim.task(), claim.token());
    if (inputs.isEmpty()) {
      finish(claim, "skipped", "INELIGIBLE", null);
      return;
    }
    var input = inputs.getFirst();
    try {
      var protocol = TagAnalysisProtocol.find((String)input.get("protocol")).orElseThrow();
      var result = client.analyze(protocol, (String)input.get("base_url"), (String)input.get("provider_model_id"),
          (String)input.get("encrypted_api_key"), (int)input.get("timeout_ms"), (String)input.get("prompt"));
      finish(claim, "succeeded", null, result);
    } catch (TagAnalysisClient.Failure failure) {
      boolean retry = failure.error.retryable && claim.attempt() <= claim.maxRetries();
      finish(claim, retry ? "pending" : "failed", failure.error.name(), null);
    }
  }

  private void finish(Claim claim, String status, String failure, TagAnalysisClient.Analysis result) {
    // A late result cannot overwrite a newer claim, a disabled epoch or a change to private.
    jdbc.update("""
        with current_task as (
          select t.id,(s.enabled and s.version=j.settings_version and
        """ + ELIGIBLE + """
          ) as eligible
          from generation_tasks t join generation_tag_analyses j on j.task_id=t.id
          join system_tag_analysis_settings s on s.id=1 where t.id=?
        )
        update generation_tag_analyses j
        set status=case when c.eligible then ? else 'skipped' end, claim_token=null,
            failure_code=case when c.eligible then ? else 'INELIGIBLE' end,
            title=case when c.eligible then ? end,
            tags=case when c.eligible then ?::text[] else '{}'::text[] end,
            due_at=now()+?*interval '1 second', updated_at=now()
        from current_task c where j.task_id=c.id and j.claim_token=?
        """, claim.task(), status, failure, result == null ? null : result.title(),
        new SqlArrayValue("text", result == null ? new Object[0] : result.tags().toArray()),
        1 << claim.attempt(), claim.token());
  }
}
