package com.dreamspace.shared.credits;

import com.dreamspace.shared.images.GptImage2Parameters;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reconcile already submitted work without calling a model. Object reads never hold
 * an account lock. All decisions are checked again under the account and task locks.
 */
public final class GenerationReconciliationService {
  private final JdbcTemplate jdbc;
  private final ObjectStorage storage;
  private final GenerationSettlementService settlement;
  private final TransactionTemplate tx;

  public GenerationReconciliationService(JdbcTemplate jdbc, ObjectStorage storage) {
    this.jdbc = jdbc;
    this.storage = storage;
    this.settlement = new GenerationSettlementService(jdbc);
    this.tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
  }

  /** Same transaction as the worker's transition to reconciliation_required. Never backfill on upgrade. */
  public static void schedule(JdbcTemplate jdbc, UUID id, boolean invalidHtml) {
    jdbc.update("""
        insert into generation_reconciliations(task_id,invalid_html,deadline_at,next_check_at)
        values (?, ?, now() + case when ? then interval '0' else interval '15 minutes' end, now())
        """, id, invalidHtml, invalidHtml);
  }

  /** Lease a bounded number of due rows. Other nodes and restarts can take over expired leases. */
  public List<UUID> claim(int limit) {
    return jdbc.query("""
        with due as (
          select task_id from generation_reconciliations
          where resolved_at is null and next_check_at<=now()
          order by next_check_at,task_id limit ? for update skip locked
        )
        update generation_reconciliations r set next_check_at=case
          when r.deadline_at>now() then least(r.deadline_at,now()+interval '2 minutes')
          else now()+interval '2 minutes' end
        from due where r.task_id=due.task_id returning r.task_id
        """, (rs, n) -> rs.getObject(1, UUID.class), limit);
  }

  public enum Outcome { RELEASED, RECOVERED, WAITING, ALREADY_HANDLED }
  public record Decision(UUID userId, long points, String operator, String reason) {}
  private record Task(UUID user, int count, long points, boolean scheduled, boolean due, boolean html) {}
  private record Asset(int index, String key, ImagePayloadValidator.ImageMetadata metadata) {}

  public static final class Blocked extends RuntimeException {
    private final String kind;
    private Blocked(String kind) { super(kind); this.kind = kind; }
    public String kind() { return kind; }
  }

  public Outcome automatic(UUID id) {
    try {
      return reconcile(id, null);
    } catch (Blocked blocked) {
      jdbc.update("""
          update generation_reconciliations set issue=?, next_check_at=case
            when deadline_at>now() then least(deadline_at,now()+interval '1 minute')
            else now()+interval '1 minute' end
          where task_id=? and resolved_at is null
          """, blocked.kind(), id);
      throw blocked;
    }
  }

  public Outcome manual(UUID id, Decision decision) {
    if (decision == null || decision.userId() == null || decision.points() < 1
        || decision.operator() == null || decision.operator().isBlank()
        || decision.reason() == null || decision.reason().isBlank() || decision.reason().length() > 300)
      throw new IllegalArgumentException("Missing reconciliation evidence");
    return reconcile(id, decision);
  }

  private Task current(UUID id, boolean lock) {
    var rows = jdbc.query("""
        select t.user_id,t.image_count,t.reserved_points,r.task_id is not null,
               r.deadline_at <= now(),r.invalid_html
        from generation_tasks t left join generation_reconciliations r on r.task_id=t.id
        where t.id=? and t.status='reconciliation_required' and t.claim_token is null and r.resolved_at is null
        """ + (lock ? " for update of t" : ""),
        (rs, n) -> new Task(rs.getObject(1,UUID.class), rs.getInt(2), rs.getLong(3),
            rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6)), id);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  private Outcome reconcile(UUID id, Decision decision) {
    Task before = current(id, false);
    if (before == null || decision == null && !before.scheduled()) return Outcome.ALREADY_HANDLED;
    if (decision != null && (!before.user().equals(decision.userId()) || before.points() != decision.points()
        || before.scheduled() && !before.due())) throw new Blocked("changed");
    if (before.count() < 1 || before.count() > 8) throw new Blocked("assets");
    List<Asset> found = inspect(id, before.count(), decision != null);
    return tx.execute(ignored -> {
      // Session removal and new reservations lock the account first as well.
      if (jdbc.queryForList("select user_id from credit_accounts where user_id=? for update", before.user()).isEmpty())
        throw new Blocked("ledger");
      Task task = current(id, true);
      if (task == null) return Outcome.ALREADY_HANDLED;
      if (!before.user().equals(task.user()) || task.points()!=before.points() || task.count()!=before.count()
          || task.scheduled()!=before.scheduled()) throw new Blocked("ledger");
      validateAssets(id, found);
      // Existing asset rows are never discarded. A partial object set gets the whole recovery window.
      if (decision == null && !before.due() && found.size() < task.count()) {
        jdbc.update("update generation_reconciliations set next_check_at=deadline_at,issue=null where task_id=?", id);
        return Outcome.WAITING;
      }
      validateReservation(id);
      boolean recovered = !found.isEmpty();
      String resolution = recovered ? "recovered" : decision != null ? "manual" : task.html() ? "invalid_html" : "timeout";
      String reason = decision != null ? decision.reason().strip() : switch (resolution) {
        case "recovered" -> "已恢复存储中的图片，按审核规则结算";
        case "invalid_html" -> "上游返回网页，未取得图片，已释放预占";
        default -> "核对到期，未取得图片，已释放预占";
      };
      if (recovered) {
        restore(id, found);
      } else {
        settlement.releaseUnconfirmed(id);
      }
      if (!task.scheduled()) {
        // An old task enters the audit table only on a successful manual release.
        jdbc.update("""
            insert into generation_reconciliations
              (task_id,started_at,resolution,resolved_at,operator_no,reason,released_points)
            select id,coalesce((select max(occurred_at) from generation_task_lifecycle_events e
              where e.task_id=t.id and e.to_status='reconciliation_required'),created_at),
              'manual',now(),?,?,? from generation_tasks t where id=?
            """, decision.operator(), reason, task.points(), id);
      } else {
        int written = jdbc.update("""
            update generation_reconciliations set resolution=?,resolved_at=now(),next_check_at=null,
              issue=null,operator_no=?,reason=?,released_points=?
            where task_id=? and resolved_at is null
            """, resolution, decision == null ? null : decision.operator(), reason, recovered ? null : task.points(), id);
        if (written != 1) throw new Blocked("ledger");
      }
      return recovered ? Outcome.RECOVERED : Outcome.RELEASED;
    });
  }

  /** Validate the original movement, its owner, FIFO splits and the account-wide outstanding holds. */
  private void validateReservation(UUID id) {
    Boolean valid = jdbc.queryForObject("""
        select t.charged_points=0 and t.reserved_points=t.image_count::bigint*t.image_cost_points
          and (select count(*) from credit_transactions c where c.task_id=t.id)=1
          and exists (
            select 1 from credit_transactions c where c.task_id=t.id and c.user_id=t.user_id
              and c.type='reserve' and c.points=t.reserved_points
              and (select sum(a.points) from credit_allocations a join credit_grants g on g.id=a.grant_id
                   where a.transaction_id=c.id and g.user_id=t.user_id
                     and g.granted_points-g.consumed_points-g.refund_held_points-g.refunded_points>=a.points)=c.points
          )
          and not exists (
            select 1 from credit_grants g
              join credit_allocations a on a.grant_id=g.id
              join credit_transactions c on c.id=a.transaction_id and c.type='reserve'
              join generation_tasks p on p.id=c.task_id
            where g.user_id=t.user_id and p.status in ('queued','running','reviewing','reconciliation_required')
            group by g.id
            having sum(a.points)>g.granted_points-g.consumed_points-g.refund_held_points-g.refunded_points
              or bool_or(c.user_id<>g.user_id or p.user_id<>g.user_id)
          )
          and b.frozen_points=(select sum(p.reserved_points) from generation_tasks p
            where p.user_id=t.user_id and p.status in ('queued','running','reviewing','reconciliation_required'))
          and b.available_points+b.frozen_points=(select sum(g.granted_points-g.consumed_points-g.refund_held_points-g.refunded_points)
            from credit_grants g where g.user_id=t.user_id)
        from generation_tasks t join credit_accounts b on b.user_id=t.user_id where t.id=?
        """, Boolean.class, id);
    if (!Boolean.TRUE.equals(valid)) throw new Blocked("ledger");
  }

  private List<Asset> inspect(UUID id, int count, boolean manual) {
    List<Asset> result = new ArrayList<>();
    try {
      for (int index=0; index<count; index++) {
        boolean seen = false;
        for (String suffix : List.of("png", "jpg", "webp")) {
          String key = "generation/" + id + "/" + index + "." + suffix;
          if (!storage.exists(key)) continue;
          if (manual || seen) throw new Blocked("assets");
          seen = true;
          try (var input = storage.get(key)) {
            var metadata = ImagePayloadValidator.validate(input.readNBytes(GptImage2Parameters.MAX_REFERENCE_BYTES+1));
            result.add(new Asset(index, key, metadata));
          }
        }
      }
    } catch (Blocked blocked) {
      throw blocked;
    } catch (ImagePayloadValidator.InvalidImageException invalid) {
      throw new Blocked("assets");
    } catch (RuntimeException | IOException unavailable) {
      throw new Blocked("storage");
    }
    return result;
  }

  /** Only matching unreviewed rows can be resumed. Missing objects and ownership conflicts need attention. */
  private void validateAssets(UUID id, List<Asset> found) {
    if (found.isEmpty() && Boolean.TRUE.equals(jdbc.queryForObject("""
        select exists(select 1 from task_attempts where task_id=? and lifecycle_state='assets_persisted')
        """, Boolean.class, id))) throw new Blocked("assets");
    var rows = jdbc.queryForList("""
        select asset_index,object_key,review_status,reviewed_at,storage_deleted_at,content_type,pixel_width,pixel_height,byte_size
        from generation_assets where task_id=? for update
        """, id);
    for (var row : rows) {
      int index = ((Number) row.get("asset_index")).intValue();
      Asset asset = found.stream().filter(a -> a.index() == index).findFirst()
          .orElseThrow(() -> new Blocked("assets"));
      var meta = asset.metadata();
      if (!asset.key().equals(row.get("object_key")) || !"pending".equals(row.get("review_status"))
          || row.get("reviewed_at") != null || row.get("storage_deleted_at") != null
          || (row.get("content_type") != null && !meta.contentType().equals(row.get("content_type")))
          || differs(row.get("pixel_width"), meta.width()) || differs(row.get("pixel_height"), meta.height())
          || differs(row.get("byte_size"), meta.byteSize())) throw new Blocked("assets");
    }
    for (var asset : found) {
      if (Boolean.TRUE.equals(jdbc.queryForObject(
          "select exists(select 1 from generation_assets where object_key=? and task_id<>?)",
          Boolean.class, asset.key(), id))) throw new Blocked("assets");
    }
  }

  private static boolean differs(Object saved, long actual) {
    return saved instanceof Number number && number.longValue() != actual;
  }

  private void restore(UUID id, List<Asset> assets) {
    for (Asset asset : assets) {
      var info = asset.metadata();
      jdbc.update("""
          insert into generation_assets(task_id,asset_index,object_key,content_type,pixel_width,pixel_height,byte_size)
          values (?,?,?,?,?,?,?)
          on conflict (task_id,asset_index) do update set
            content_type=excluded.content_type,pixel_width=excluded.pixel_width,
            pixel_height=excluded.pixel_height,byte_size=excluded.byte_size
          """, id, asset.index(), asset.key(), info.contentType(), info.width(), info.height(), info.byteSize());
    }
    jdbc.update("update generation_tasks set status='reviewing',updated_at=now() where id=?", id);
    jdbc.update("""
        update task_attempts set lifecycle_state='assets_persisted'
        where task_id=? and attempt_no=(select max(attempt_no) from task_attempts where task_id=?)
        """, id, id);
    new GenerationReviewPolicy(jdbc, settlement).apply(id);
  }
}
