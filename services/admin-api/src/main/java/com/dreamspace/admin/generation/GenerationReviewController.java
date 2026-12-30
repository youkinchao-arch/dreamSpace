package com.dreamspace.admin.generation;

import com.dreamspace.shared.tags.ArtworkMetadata;
import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.storage.ObjectStorage;
import java.io.InputStream;
import java.util.*;
import java.time.OffsetDateTime;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/generation")
public class GenerationReviewController {
  private final JdbcTemplate jdbc;
  private final GenerationSettlementService settlement;
  private final TransactionTemplate transaction;
  private final ObjectStorage storage;
  private final com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle;
  /** Compatibility constructor for unit tests that do not exercise image viewing. */
  public GenerationReviewController(JdbcTemplate jdbc) {
    this(jdbc, null);
  }
  public GenerationReviewController(JdbcTemplate jdbc, ObjectStorage storage) { this(jdbc,storage,null); }
  @Autowired
  public GenerationReviewController(JdbcTemplate jdbc, ObjectStorage storage, com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle) {
    this.jdbc = jdbc;
    this.storage = storage;
    this.lifecycle = lifecycle;
    settlement = new GenerationSettlementService(jdbc);
    transaction = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
  }
  @GetMapping("/review-policy")
  public ReviewPolicyRequest reviewPolicy() {
    return new ReviewPolicyRequest(jdbc.queryForObject(
        "select review_required from generation_review_policy where id=1", Boolean.class));
  }

  @PutMapping("/review-policy")
  public ReviewPolicyRequest updateReviewPolicy(@RequestBody ReviewPolicyRequest request) {
    if (request == null || request.reviewRequired() == null)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "必须提供图片审核开关状态");
    jdbc.update("update generation_review_policy set review_required=?,updated_at=now() where id=1", request.reviewRequired());
    return request;
  }

  public record ReviewPolicyRequest(Boolean reviewRequired) {}
  @GetMapping("/assets/{assetId}/download")
  public ResponseEntity<InputStreamResource> download(@PathVariable UUID assetId) {
    return image(assetId, false);
  }
  /** Admin-only review preview; this must not relax the approved-only download contract. */
  @GetMapping("/assets/{assetId}/preview")
  public ResponseEntity<InputStreamResource> preview(@PathVariable UUID assetId) {
    return image(assetId, true);
  }
  private ResponseEntity<InputStreamResource> image(UUID assetId, boolean preview) {
    if (storage == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "图片存储服务不可用");
    final java.util.Map<String,Object> asset;
    try {
      asset = jdbc.queryForMap(preview
          ? "select object_key,coalesce(content_type,'image/png') content_type from generation_assets where id=? and storage_deleted_at is null and review_status in ('pending','approved')"
          : "select object_key,coalesce(content_type,'image/png') content_type from generation_assets where id=? and storage_deleted_at is null and review_status='approved'", assetId);
    } catch (EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, preview ? "图片不存在或不可预览" : "图片不存在或尚未通过审核");
    }
    String key=String.valueOf(asset.get("object_key"));
    String mime=String.valueOf(asset.get("content_type"));
    if (!storage.exists(key)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图片文件不存在");
    InputStream image = storage.get(key);
    return ResponseEntity.ok().contentType(MediaType.parseMediaType(mime))
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .header("X-Content-Type-Options", "nosniff")
        .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"review-" + assetId + extension(mime) + "\"")
        .body(new InputStreamResource(image));
  }
  private static String extension(String mime){return switch(mime){case "image/jpeg"->".jpg";case "image/webp"->".webp";default->".png";};}

  /**
   * Read-only risk/review snapshot for the admin console. This endpoint deliberately
   * does not claim tasks or change review, settlement, credit, or generation state.
   */
  @GetMapping("/risk-summary")
  public Map<String, Object> riskSummary() {
    Boolean reviewRequired = jdbc.queryForObject(
        "select review_required from generation_review_policy where id=1", Boolean.class);
    OffsetDateTime policyUpdatedAt = jdbc.queryForObject(
        "select updated_at from generation_review_policy where id=1", OffsetDateTime.class);
    long reviewingTasks = count("select count(*) from generation_tasks where status='reviewing'");
    long pendingAssets = count("""
        select count(*) from generation_assets a
        join generation_tasks t on t.id=a.task_id
        where t.status='reviewing' and a.review_status='pending'
        """);
    long reconciliationTasks = count("select count(*) from generation_tasks where status='reconciliation_required'");
    OffsetDateTime oldestReviewAt = timestamp(
        "select min(created_at) from generation_tasks where status='reviewing'");
    OffsetDateTime recentSince = OffsetDateTime.now().minusHours(24);
    long recentReviewTasks = count("""
        select count(*) from generation_tasks
        where status in ('reviewing','reconciliation_required') and updated_at >= ?
        """, recentSince);
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("reviewRequired", Boolean.TRUE.equals(reviewRequired));
    result.put("policyUpdatedAt", policyUpdatedAt);
    result.put("reviewingTasks", reviewingTasks);
    result.put("pendingAssets", pendingAssets);
    result.put("reconciliationTasks", reconciliationTasks);
    result.put("recentReviewTasks24h", recentReviewTasks);
    result.put("oldestReviewAt", oldestReviewAt);
    result.put("checkedAt", OffsetDateTime.now());
    return result;
  }

  private long count(String sql, Object... args) {
    Long value = jdbc.queryForObject(sql, Long.class, args);
    return value == null ? 0L : value;
  }

  private OffsetDateTime timestamp(String sql, Object... args) {
    return jdbc.queryForObject(sql, OffsetDateTime.class, args);
  }

  @GetMapping("/tasks") public Object tasks(@RequestParam(defaultValue = "reviewing") String status,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to, @RequestParam(required = false) String operator) {
    if (!Set.of("all", "reviewing", "reconciliation_required", "succeeded", "partially_succeeded", "rejected", "failed").contains(status))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的任务状态");
    StringBuilder sql = new StringBuilder("""
        select t.id,t.user_id,u.email operator_email,u.nickname user_nickname,t.aspect_ratio,t.resolution,t.image_count,t.status,t.is_private,t.deleted_at,
          t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,
          (t.reference_object_key is not null) as has_reference_image,
          t.reserved_points,t.charged_points,t.created_at,t.updated_at,t.failure_reason,
          extract(epoch from (t.updated_at-t.created_at))*1000 duration_ms,
          r.deadline_at reconciliation_deadline,r.issue reconciliation_issue,r.resolution reconciliation_resolution,
          r.operator_no reconciliation_operator,r.reason reconciliation_reason,r.resolved_at reconciliation_resolved_at,
          (r.deadline_at is null or r.deadline_at<=now()) reconciliation_due,
          (select sum(c.points) from credit_transactions c where c.task_id=t.id and c.type='release') released_points,
          coalesce(a.asset_count,0) actual_image_count,coalesce(a.publishable_asset_count,0) publishable_image_count,
          (select ta.provider_model_id from task_attempts ta where ta.task_id=t.id order by ta.attempt_no desc limit 1) actual_model_id,
          (select ta.provider_code from task_attempts ta where ta.task_id=t.id order by ta.attempt_no desc limit 1) actual_provider_code,
          (select ta.node_role from task_attempts ta where ta.task_id=t.id order by ta.attempt_no desc limit 1) actual_node_role,
          (select count(*) from task_attempts ta where ta.task_id=t.id) attempt_count
        from generation_tasks t left join users u on u.id=t.user_id
        left join generation_reconciliations r on r.task_id=t.id
        left join (select ga.task_id,count(*) asset_count,count(*) filter (where ga.review_status='approved' and ga.storage_deleted_at is null and not exists(select 1 from inspiration_items i where i.asset_id=ga.id)) publishable_asset_count from generation_assets ga group by ga.task_id) a on a.task_id=t.id
        where (t.deleted_at is null or t.status in ('reviewing','reconciliation_required'))
        """);
    List<Object> args = new ArrayList<>();
    if (!"all".equals(status)) { sql.append(" and t.status=?"); args.add(status); }
    if (from != null && !from.isBlank()) { sql.append(" and t.created_at >= ?::date"); args.add(from); }
    if (to != null && !to.isBlank()) { sql.append(" and t.created_at < (?::date + interval '1 day')"); args.add(to); }
    if (operator != null && !operator.isBlank()) { sql.append(" and (u.email ilike ? or coalesce(u.nickname,'') ilike ? or cast(t.user_id as text)=?)"); args.add("%"+operator.trim()+"%"); args.add("%"+operator.trim()+"%"); args.add(operator.trim()); }
    sql.append(" order by t.created_at desc limit 100");
    return jdbc.queryForList(sql.toString(), args.toArray());
  }

  /** Direct lookup used by dashboard settlement drill-down; it is independent of the review list window. */
  @GetMapping("/tasks/{taskId}") public Object task(@PathVariable UUID taskId) {
    try {
      return jdbc.queryForMap("""
        select t.id,t.user_id,u.email operator_email,u.nickname user_nickname,t.aspect_ratio,t.resolution,t.image_count,t.status,t.is_private,t.deleted_at,
          t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,
          (t.reference_object_key is not null) as has_reference_image,
          t.reserved_points,t.charged_points,t.created_at,t.updated_at,t.failure_reason,
          extract(epoch from (t.updated_at-t.created_at))*1000 duration_ms,
          r.deadline_at reconciliation_deadline,r.issue reconciliation_issue,r.resolution reconciliation_resolution,
          r.operator_no reconciliation_operator,r.reason reconciliation_reason,r.resolved_at reconciliation_resolved_at,
          (r.deadline_at is null or r.deadline_at<=now()) reconciliation_due,
          (select sum(c.points) from credit_transactions c where c.task_id=t.id and c.type='release') released_points,
          coalesce(a.asset_count,0) actual_image_count,coalesce(a.publishable_asset_count,0) publishable_image_count,
          (select ta.provider_model_id from task_attempts ta where ta.task_id=t.id order by ta.attempt_no desc limit 1) actual_model_id,
          (select ta.provider_code from task_attempts ta where ta.task_id=t.id order by ta.attempt_no desc limit 1) actual_provider_code,
          (select ta.node_role from task_attempts ta where ta.task_id=t.id order by ta.attempt_no desc limit 1) actual_node_role,
          (select count(*) from task_attempts ta where ta.task_id=t.id) attempt_count
        from generation_tasks t left join users u on u.id=t.user_id
        left join generation_reconciliations r on r.task_id=t.id
        left join (select ga.task_id,count(*) asset_count,count(*) filter (where ga.review_status='approved' and ga.storage_deleted_at is null and not exists(select 1 from inspiration_items i where i.asset_id=ga.id)) publishable_asset_count from generation_assets ga group by ga.task_id) a on a.task_id=t.id
        where t.id=?
        """, taskId);
    } catch (org.springframework.dao.EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在");
    }
  }

  public record ReleaseRequest(UUID userId, long points, String reason) {}

  @PostMapping("/tasks/{taskId}/release")
  public Object release(@PathVariable UUID taskId, @RequestBody ReleaseRequest body,
      @RequestAttribute(value="dreamspace.admin.canReleaseGeneration",required=false) Boolean permitted,
      @RequestAttribute(value="dreamspace.admin.employeeNo",required=false) String operator) {
    if (!Boolean.TRUE.equals(permitted) || operator == null || operator.isBlank())
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要生成管理与额度管理写权限");
    if (body == null || body.reason() == null || body.reason().isBlank() || body.reason().length() > 300
        || body.points() < 1 || body.userId() == null)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请确认账号、点数并填写核对原因");
    try {
      var decision = new GenerationReconciliationService.Decision(body.userId(), body.points(), operator, body.reason());
      var outcome = new GenerationReconciliationService(jdbc, storage).manual(taskId, decision);
      if (outcome != GenerationReconciliationService.Outcome.RELEASED)
        throw new ResponseStatusException(HttpStatus.CONFLICT, "任务状态已变化，请刷新核对");
      return Map.of("taskId",taskId,"releasedPoints",body.points(),"status","failed");
    } catch (GenerationReconciliationService.Blocked blocked) {
      throw switch (blocked.kind()) {
        case "storage" -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "存储暂不可用，未释放预占");
        case "assets" -> new ResponseStatusException(HttpStatus.CONFLICT, "任务存在图片或待核对资产，已停止释放");
        case "ledger" -> new ResponseStatusException(HttpStatus.CONFLICT, "预占账目不一致，已停止释放");
        default -> new ResponseStatusException(HttpStatus.CONFLICT, "任务信息变化或尚未到期，请刷新核对");
      };
    }
  }

  @GetMapping("/tasks/{taskId}/attempts")
  public Object attempts(@PathVariable UUID taskId) {
    return jdbc.queryForList("""
        with ordered as (
          select a.*, lead(a.node_role) over(order by a.attempt_no) next_role,
                 lead(a.attempt_no) over(order by a.attempt_no) next_attempt
          from task_attempts a where a.task_id=?
        )
        select attempt_no,node_role,provider_code,provider_model_id,response_status,error_type,error_message,
               duration_ms,upstream_request_id,upstream_image_count,lifecycle_state,persistence_error,created_at,request_snapshot->>'count' requested_image_count,
               coalesce(failover_reason, case
                 when next_role='backup' then '主节点失败，已切换备用节点'
                 when error_type is null then null
                 when response_status=429 or response_status between 500 and 599
                   then 'HTTP 错误符合切备条件（429/5xx），但没有后续备用尝试记录；可能未配置可用备用节点或执行中断，原因无法仅凭现有记录确定'
                 when response_status is not null then '未切备：HTTP '||response_status||' 不在自动切备范围（仅 429、5xx 切备）'
                 else '记录错误类型：'||coalesce(error_type,'未知异常')||'；没有后续备用尝试记录，需按当前 IOException/429/5xx 规则判断，现有字段不足以确定未切备原因'
               end) failover_reason
        from ordered order by attempt_no
        """, taskId);
  }
  @GetMapping("/tasks/{taskId}/assets") public Object assets(@PathVariable UUID taskId){return jdbc.queryForList("select a.id,a.task_id,a.asset_index,a.object_key,a.content_type,a.pixel_width,a.pixel_height,a.byte_size,a.review_status,a.reviewed_at,a.expires_at,a.storage_deleted_at,i.publish_status inspiration_publish_status from generation_assets a left join inspiration_items i on i.asset_id=a.id where a.task_id=? order by a.asset_index",taskId);}
  /** Inspiration is intentionally nested under the existing Content & Generation module. */
  @GetMapping("/inspirations") public Object inspirations(@RequestParam(defaultValue = "") String status) {
    if (!status.isBlank() && !Set.of("draft", "published", "off_shelf").contains(status))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的灵感状态");
    return jdbc.queryForList("select i.id,i.asset_id," + ArtworkMetadata.TITLE_COLUMN + "i.public_prompt,i.aspect_ratio,i.resolution,i.image_count,"
        + "t.image_parameters->>'quality' as quality,t.image_parameters->>'outputFormat' as output_format,ga.pixel_width,ga.pixel_height,ga.content_type,ga.byte_size,"
        + "i.authorization_status,i.review_status,i.publish_status,i.sort_order,i.published_at,ga.object_key,coalesce(u.nickname,'用户'||right(replace(u.id::text,'-',''),8)) author from inspiration_items i join generation_assets ga on ga.id=i.asset_id join generation_tasks t on t.id=ga.task_id join users u on u.id=t.user_id"
        + ArtworkMetadata.PUBLIC_JOIN + "where (?='' or i.publish_status=?) order by i.sort_order desc,i.published_at desc nulls last", status, status);
  }
  @PostMapping("/tasks/{taskId}/inspirations")
  public Object publishInspiration(@PathVariable UUID taskId, @RequestBody InspirationRequest request) {
    if (request == null || request.assetIndex() == null || request.assetIndex() < 0)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片序号无效");
    try {
      return transaction.execute(ignored -> publishAsset(taskId, request.assetIndex()));
    } catch (EmptyResultDataAccessException e) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "图片不存在、未通过审核或已发布为灵感");
    }
  }
  @PostMapping("/inspirations/batch-publish")
  public Object publishInspirations(@RequestBody InspirationBatchPublishRequest request) {
    if (request == null || request.assetIds() == null || request.assetIds().isEmpty() || request.assetIds().size() > 500
        || request.assetIds().stream().anyMatch(Objects::isNull))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 500 张图片");
    return transaction.execute(ignored -> {
      var results = new ArrayList<Map<String,Object>>();
      int published = 0;
      for (UUID assetId : new LinkedHashSet<>(request.assetIds())) {
        try {
          UUID taskId = jdbc.queryForObject("select task_id from generation_assets where id=?", UUID.class, assetId);
          Map<String,Object> asset = jdbc.queryForMap("select asset_index from generation_assets where id=?", assetId);
          Map<String,Object> outcome = publishAsset(taskId, ((Number)asset.get("asset_index")).intValue());
          String result = "published".equals(outcome.get("publish_status")) && Boolean.TRUE.equals(outcome.get("created")) ? "published" : "already_published";
          if ("published".equals(result)) published++;
          results.add(Map.of("assetId", assetId, "result", result));
        } catch (EmptyResultDataAccessException missing) {
          results.add(Map.of("assetId", assetId, "result", "skipped", "reason", "图片不存在、未通过审核或已清理"));
        } catch (ResponseStatusException invalid) {
          results.add(Map.of("assetId", assetId, "result", "skipped", "reason", invalid.getReason() == null ? "当前图片不可发布" : invalid.getReason()));
        }
      }
      return Map.of("requestedCount", results.size(), "publishedCount", published,
          "skippedCount", results.size() - published, "results", results);
    });
  }

  @PostMapping("/inspirations/batch-publish-tasks")
  public Object publishInspirationsFromTasks(@RequestBody InspirationBatchTaskRequest request) {
    if (request == null || request.taskIds() == null || request.taskIds().isEmpty() || request.taskIds().size() > 100
        || request.taskIds().stream().anyMatch(Objects::isNull))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 100 个生成任务");
    return transaction.execute(ignored -> {
      var results = new ArrayList<Map<String,Object>>();
      int published = 0;
      int skipped = 0;
      for (UUID taskId : new LinkedHashSet<>(request.taskIds())) {
        try {
          Map<String,Object> parent = jdbc.queryForMap("select is_private,deleted_at from generation_tasks where id=? for update", taskId);
          if (Boolean.TRUE.equals(parent.get("is_private")) || parent.get("deleted_at") != null) {
            skipped++;
            results.add(Map.of("taskId", taskId, "publishedCount", 0, "skippedCount", 1,
                "result", Boolean.TRUE.equals(parent.get("is_private")) ? "private" : "deleted"));
            continue;
          }
          List<Map<String,Object>> assets = jdbc.queryForList("""
              select a.asset_index from generation_assets a
              left join inspiration_items i on i.asset_id=a.id
              where a.task_id=? and a.review_status='approved' and a.storage_deleted_at is null and i.id is null
              order by a.asset_index
              """, taskId);
          int taskPublished = 0;
          int taskSkipped = 0;
          for (Map<String,Object> asset : assets) {
            try {
              Map<String,Object> outcome = publishAsset(taskId, ((Number)asset.get("asset_index")).intValue());
              if (Boolean.TRUE.equals(outcome.get("created"))) taskPublished++;
              else taskSkipped++;
            } catch (EmptyResultDataAccessException | ResponseStatusException unavailable) {
              taskSkipped++;
            }
          }
          if (assets.isEmpty()) taskSkipped++;
          published += taskPublished;
          skipped += taskSkipped;
          results.add(Map.of("taskId", taskId, "publishedCount", taskPublished, "skippedCount", taskSkipped,
              "result", taskPublished > 0 ? "published" : "skipped"));
        } catch (EmptyResultDataAccessException missing) {
          skipped++;
          results.add(Map.of("taskId", taskId, "publishedCount", 0, "skippedCount", 1, "result", "missing"));
        }
      }
      return Map.of("requestedTaskCount", request.taskIds().size(), "publishedCount", published,
          "skippedCount", skipped, "results", results);
    });
  }

  private Map<String,Object> publishAsset(UUID taskId, int assetIndex) {
    Map<String,Object> parent = jdbc.queryForMap("select is_private,deleted_at from generation_tasks where id=? for update", taskId);
    if (Boolean.TRUE.equals(parent.get("is_private"))) throw new ResponseStatusException(HttpStatus.CONFLICT, "用户已设为隐私内容，不可发布为灵感");
    if (parent.get("deleted_at") != null) throw new ResponseStatusException(HttpStatus.CONFLICT, "用户已删除任务，不可新发布为灵感");
    Map<String,Object> source = jdbc.queryForMap("""
        select a.id asset_id,t.prompt,t.aspect_ratio,t.resolution,t.image_count
        from generation_assets a join generation_tasks t on t.id=a.task_id
        where a.task_id=? and a.asset_index=? and a.review_status='approved' and a.storage_deleted_at is null
        """, taskId, assetIndex);
    UUID assetId = (UUID)source.get("asset_id");
    var inserted = jdbc.queryForList("""
        insert into inspiration_items(asset_id,title,public_prompt,aspect_ratio,resolution,image_count,
          category,authorization_status,review_status,publish_status,published_at)
        values(?, '', ?, ?, ?, ?, '推荐','internal','approved','published',now())
        on conflict (asset_id) do nothing
        returning id,asset_id,title,public_prompt,aspect_ratio,resolution,image_count,publish_status,published_at
        """, assetId, source.get("prompt"), source.get("aspect_ratio"), source.get("resolution"), source.get("image_count"));
    if (!inserted.isEmpty()) {
      var created = new LinkedHashMap<String,Object>(inserted.getFirst());
      created.put("created", true);
      return created;
    }
    Map<String,Object> existing = jdbc.queryForMap("select id,asset_id,publish_status from inspiration_items where asset_id=?", assetId);
    existing.put("created", false);
    return existing;
  }
  @PatchMapping("/inspirations/{id}")
  public Object updateInspiration(@PathVariable UUID id, @RequestBody InspirationStatusRequest request) {
    if (request == null || !Set.of("published", "off_shelf").contains(request.publishStatus()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感状态无效");
    try { return transaction.execute(ignored -> {
      UUID taskId=jdbc.queryForObject("select a.task_id from inspiration_items i join generation_assets a on a.id=i.asset_id where i.id=?",UUID.class,id);
      Boolean privateContent=jdbc.queryForObject("select is_private from generation_tasks where id=? for update",Boolean.class,taskId);
      if("published".equals(request.publishStatus()) && Boolean.TRUE.equals(privateContent))
        throw new ResponseStatusException(HttpStatus.CONFLICT,"用户已设为隐私内容，不可上架灵感");
      return jdbc.queryForMap("update inspiration_items set publish_status=?,updated_at=now() where id=? and exists(select 1 from generation_assets a where a.id=inspiration_items.asset_id and a.storage_deleted_at is null) returning id,publish_status,updated_at", request.publishStatus(), id);
    }); }
    catch (EmptyResultDataAccessException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "灵感不存在"); }
  }
  @PatchMapping("/inspirations/batch-status")
  public Map<String, Object> updateInspirationsStatus(@RequestBody InspirationBatchStatusRequest request) {
    if (request == null || request.ids() == null || request.ids().isEmpty() || request.ids().size() > 500)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择 1 至 500 条灵感");
    if (request.ids().stream().anyMatch(Objects::isNull))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感 ID 无效");
    if (new HashSet<>(request.ids()).size() != request.ids().size())
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感列表包含重复项目");
    if (request.publishStatus() == null || !Set.of("published", "off_shelf").contains(request.publishStatus()))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "灵感状态无效");

    String inspirationIds = request.ids().stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(","));
    return transaction.execute(ignored -> {
      List<UUID> taskIds = jdbc.queryForList("""
          select distinct a.task_id from inspiration_items i
          join generation_assets a on a.id=i.asset_id
          where i.id=any(string_to_array(?, ',')::uuid[])
          order by a.task_id
          """, UUID.class, inspirationIds);
      if (taskIds.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "灵感不存在");
      String taskIdList = taskIds.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(","));
      jdbc.queryForList("""
          select id from generation_tasks
          where id=any(string_to_array(?, ',')::uuid[])
          order by id for update
          """, UUID.class, taskIdList);

      List<Map<String, Object>> rows = jdbc.queryForList("""
          select i.id,i.publish_status,a.storage_deleted_at,t.is_private
          from inspiration_items i
          join generation_assets a on a.id=i.asset_id
          join generation_tasks t on t.id=a.task_id
          where i.id=any(string_to_array(?, ',')::uuid[])
          order by i.id
          for update of i,a
          """, inspirationIds);
      if (rows.size() != request.ids().size())
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "部分灵感已不存在，请刷新列表后重试");
      for (Map<String, Object> row : rows) {
        if (row.get("storage_deleted_at") != null)
          throw new ResponseStatusException(HttpStatus.CONFLICT, "部分灵感图片已清理，未修改任何项目");
        if ("published".equals(request.publishStatus()) && Boolean.TRUE.equals(row.get("is_private")))
          throw new ResponseStatusException(HttpStatus.CONFLICT, "部分灵感来源已设为隐私，未修改任何项目");
      }

      int updated = jdbc.update("""
          update inspiration_items set publish_status=?,updated_at=now()
          where id=any(string_to_array(?, ',')::uuid[]) and publish_status<>?
          """, request.publishStatus(), inspirationIds, request.publishStatus());
      return Map.of("requestedCount", request.ids().size(), "updatedCount", updated,
          "unchangedCount", request.ids().size() - updated, "publishStatus", request.publishStatus());
    });
  }
  @DeleteMapping("/inspirations/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteInspiration(@PathVariable UUID id) {
    transaction.executeWithoutResult(ignored -> {
      var source=jdbc.queryForList("select a.task_id,a.id asset_id from inspiration_items i join generation_assets a on a.id=i.asset_id where i.id=?",id);
      if(source.isEmpty()) return; // repeated delete is idempotent
      UUID task=(UUID)source.getFirst().get("task_id"),asset=(UUID)source.getFirst().get("asset_id");
      jdbc.queryForList("select id from generation_tasks where id=? for update",task);
      jdbc.update("delete from inspiration_items where id=?",id);
      if(lifecycle!=null) lifecycle.requestAsset(task,asset);
    });
  }
  @PostMapping("/assets/{assetId}/review")
  public Object review(@PathVariable UUID assetId, @RequestBody ReviewRequest request) {
    if (request == null || request.approved() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "必须提供审核结论");
    }
    try {
      return transaction.execute(ignored -> {
        UUID taskId = jdbc.queryForObject("select task_id from generation_assets where id=?", UUID.class, assetId);
        // Parent first: different asset reviews serialize on one task, before changing any result.
        String taskStatus = jdbc.queryForObject("select status from generation_tasks where id=? for update", String.class, taskId);
        String previous = jdbc.queryForObject("select review_status from generation_assets where id=?", String.class, assetId);
        String decision = request.approved() ? "approved" : "rejected";
        if (!previous.equals(decision)) {
          if (!"reviewing".equals(taskStatus) || !"pending".equals(previous)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有审核结论，不能覆盖或重复结算");
          }
          jdbc.update("update generation_assets set review_status=?,reviewed_at=now() where id=?", decision, assetId);
        }
        settlement.settleReviewed(taskId);
        return jdbc.queryForMap("select id,task_id,asset_index,review_status,reviewed_at from generation_assets where id=?", assetId);
      });
    } catch (EmptyResultDataAccessException missing) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "审核任务或图片不存在");
    }
  }
  public record ReviewRequest(Boolean approved){}
  public record InspirationRequest(Integer assetIndex) {}
  public record InspirationBatchPublishRequest(List<UUID> assetIds) {}
  public record InspirationBatchTaskRequest(List<UUID> taskIds) {}
  public record InspirationStatusRequest(String publishStatus){}
  public record InspirationBatchStatusRequest(List<UUID> ids, String publishStatus){}
}
