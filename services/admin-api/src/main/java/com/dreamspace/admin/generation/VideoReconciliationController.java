package com.dreamspace.admin.generation;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.video.VideoReceipt;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Recovery never issues a new POST, changes nodes or accepts operator-supplied content. */
@RestController
@RequestMapping("/api/admin/generation/tasks/{id}/video")
public class VideoReconciliationController {
  private final JdbcTemplate jdbc;
  private final GenerationSettlementService settlement;
  private final ObjectStorage storage;
  private final ObjectMapper json;
  public VideoReconciliationController(JdbcTemplate jdbc,ObjectStorage storage,ObjectMapper json) {
    this.jdbc=jdbc; this.storage=storage; this.json=json;
    settlement=new GenerationSettlementService(jdbc);
  }

  public record Action(String action,UUID userId,long points,OffsetDateTime expectedUpdate,String reason,String evidence) {}

  @GetMapping("/events")
  public List<Map<String,Object>> events(@PathVariable UUID id) {
    return jdbc.queryForList("""
        select e.stage,e.action,e.actor,e.reason,e.evidence,e.created_at,n.role,n.version
        from video_job_events e join video_publication_nodes n on n.id=e.node_id
        where e.task_id=? order by e.id desc limit 100
        """,id);
  }

  @PostMapping("/resolve")
  @Transactional
  public Map<String,Object> resolve(@PathVariable UUID id,@RequestBody Action body,
      @RequestAttribute(value="dreamspace.admin.canReleaseGeneration",required=false) Boolean permitted,
      @RequestAttribute(value="dreamspace.admin.employeeNo",required=false) String actor) {
    if (!Boolean.TRUE.equals(permitted) || actor==null || actor.isBlank())
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,"需要生成管理与额度管理写权限");
    if (body==null || body.userId()==null || body.points()<1 || body.expectedUpdate()==null ||
        !List.of("poll","save","confirm_failed").contains(Objects.toString(body.action(),"")) ||
        invalid(body.reason()) || "confirm_failed".equals(body.action()) && invalid(body.evidence())
        || body.evidence()!=null && !body.evidence().isBlank() && invalid(body.evidence()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请核对账号和点数，填写原因；确认未交付须提供脱敏凭证编号");
    var rows=jdbc.queryForList("""
        select j.receipt::text,j.upstream_id is not null and n.revoked_at is null as can_poll,
               j.result_secret is not null and j.result_expires_at>now() and n.revoked_at is null as can_save,
               j.lease is null and j.next_run_at is null as idle
        from video_jobs j join generation_tasks t on t.id=j.task_id join video_publication_nodes n on n.id=j.node_id
        where j.task_id=? and j.stage='manual' and j.updated_at=? and t.status='reconciliation_required'
          and t.user_id=? and t.reserved_points=? and t.charged_points=0
          and not exists(select from generation_assets where task_id=t.id)
        for update of j,t
        """,id,body.expectedUpdate(),body.userId(),body.points());
    if (rows.size()!=1 || !Boolean.TRUE.equals(rows.getFirst().get("idle"))) throw changed();
    var row=rows.getFirst();
    boolean complete=false;
    if (row.get("receipt") instanceof String payload) {
      try {complete=json.readValue(payload,VideoReceipt.class).complete(storage);}
      catch (java.io.IOException | RuntimeException unavailable) {
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"暂不能核实存储回执，预占已保留");
      }
    }
    var evidence=body.evidence()==null?null:body.evidence().strip();
    jdbc.update("""
        insert into video_job_events(task_id,node_id,stage,action,actor,reason,evidence)
          select task_id,node_id,stage,?,?,?,? from video_jobs where task_id=?
        """,body.action(),actor,body.reason().strip(),evidence,id);
    if ("confirm_failed".equals(body.action())) {
      if (complete) throw new ResponseStatusException(HttpStatus.CONFLICT,"成片已保存，请恢复转存记录并审核");
      if (!ledger(id)) throw new ResponseStatusException(HttpStatus.CONFLICT,"预占账目不一致，已停止释放");
      settlement.releaseVideo(id);
      jdbc.update("""
          update video_jobs set stage='failed',result_secret=null,issue='人工核实未交付',updated_at=now() where task_id=?
          """,id);
      jdbc.update("update generation_tasks set failure_reason='已核实未交付，预占已释放' where id=?",id);
      return Map.of("taskId",id,"status","failed","releasedPoints",body.points());
    }
    if ("poll".equals(body.action())) {
      if (complete || !Boolean.TRUE.equals(row.get("can_poll"))) throw changed();
      jdbc.update("""
          update video_jobs set stage='polling',poll_count=0,check_until=now()+interval '2 hours',
            issue=null,updated_at=now(),next_run_at=now(),storage_attempts=0 where task_id=?
          """,id);
    } else {
      if (!complete && !Boolean.TRUE.equals(row.get("can_save")) && row.get("receipt")==null) throw changed();
      if (jdbc.update("""
          update video_jobs set stage='saving',storage_attempts=0,issue=null,updated_at=now(),next_run_at=now()
            where task_id=? and result_secret is not null
          """,id)!=1) throw changed();
    }
    jdbc.update("""
        update generation_tasks set status='running',failure_reason=null,claim_token=gen_random_uuid(),
          claimed_at=now(),updated_at=now() where id=?
        """,id);
    return Map.of("taskId",id,"status","running","releasedPoints",0);
  }

  private boolean ledger(UUID id) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select a.frozen_points=(select coalesce(sum(reserved_points),0) from generation_tasks
                where user_id=t.user_id and status in ('queued','running','reviewing','reconciliation_required'))
           and exists(select from credit_transactions c where c.task_id=t.id and c.user_id=t.user_id
                and c.type='reserve' and c.points=t.reserved_points)
           and not exists(select from credit_transactions c where c.task_id=t.id and c.type in ('charge','release'))
          from generation_tasks t join credit_accounts a on a.user_id=t.user_id where t.id=? for update of a
        """,Boolean.class,id));
  }
  private static boolean invalid(String value) {
    return value==null || value.isBlank() || value.length()>300 || value.contains("://")
        || value.toLowerCase(Locale.ROOT).contains("bearer ") || value.contains("base64,");
  }
  private static ResponseStatusException changed() {
    return new ResponseStatusException(HttpStatus.CONFLICT,"任务或渠道状态已变化，请刷新后核对");
  }
}
