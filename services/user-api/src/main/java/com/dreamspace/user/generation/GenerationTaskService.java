package com.dreamspace.user.generation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dreamspace.shared.images.GptImage2Parameters;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GenerationTaskService {
  public static final int MAX_PROMPT_LENGTH = 8000;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final ImagePricingService pricing;
  private final GenerationRateLimiter rateLimiter;
  private final com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle;
  private final GenerationOptionsService options;
  private final GenerationTagService tagService;

  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json) { this(jdbc, json, null, null, null, null); }
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing) { this(jdbc, json, pricing, null, null, null); }
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing,
      GenerationRateLimiter rateLimiter) { this(jdbc,json,pricing,rateLimiter,null,null); }
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing,
      GenerationRateLimiter rateLimiter, com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle) {
    this(jdbc,json,pricing,rateLimiter,lifecycle,null);
  }
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing,
      GenerationRateLimiter rateLimiter, com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle,
      GenerationOptionsService options) {
    this(jdbc,json,pricing,rateLimiter,lifecycle,options,null);
  }
  @Autowired
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing,
      GenerationRateLimiter rateLimiter, com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle,
      GenerationOptionsService options, GenerationTagService tagService) {
    this.jdbc = jdbc; this.json = json; this.pricing = pricing; this.rateLimiter = rateLimiter;
    this.lifecycle=lifecycle; this.options=options; this.tagService=tagService;
  }

  @Transactional
  public TaskView create(UUID userId, String idempotencyKey, CreateTask request) {
    validate(idempotencyKey, request);
    List<UUID> tagIds;
    try { tagIds = GenerationTagService.normalize(request.tagIds()); }
    catch (GenerationTagService.InvalidTagSelectionException invalid) { throw invalid; }
    String effectiveRatio = PromptAspectRatio.resolve(request.prompt(), request.aspectRatio());
    GptImage2Parameters.Parameters imageParameters;
    try {
      imageParameters = GptImage2Parameters.normalize(effectiveRatio, request.resolution(), request.quality(),
          request.outputFormat(), request.outputCompression(), request.background());
    } catch (IllegalArgumentException invalid) { throw new InvalidTaskException(invalid.getMessage()); }
    String effectiveResolution = imageParameters.resolution();
    String referenceKey = normalizedReference(request.referenceObjectKey());
    String fingerprint = requestFingerprint(request, effectiveRatio, effectiveResolution, imageParameters);
    Account account;
    try {
      account = jdbc.queryForObject(
          "select available_points, frozen_points from credit_accounts where user_id=? for update",
          (rs, row) -> new Account(rs.getLong(1), rs.getLong(2)), userId);
    } catch (EmptyResultDataAccessException missing) {
      throw new AccountUnavailableException();
    }

    TaskView existing = findByIdempotencyKey(userId, idempotencyKey);
    if (existing != null) {
      String oldFingerprint = jdbc.queryForObject("select request_fingerprint from generation_tasks where id=?", String.class, existing.id());
      if (oldFingerprint != null && !oldFingerprint.equals(fingerprint)) throw new IdempotencyConflictException();
      if (tagService != null && !tagIds.equals(tagService.forTask(existing.id()))) throw new TagIdempotencyConflictException();
      if (tagService == null && !tagIds.isEmpty()) throw new TagIdempotencyConflictException();
      return existing;
    }
    if (!tagIds.isEmpty()) {
      if (tagService == null) throw new IllegalStateException("Tag service is required for tagged generation requests");
      tagService.requireEnabled(tagIds);
    }
    if (options != null) options.requireRoute(referenceKey != null);
    validateReferenceOwnership(userId, referenceKey);

    boolean privateContent = Boolean.TRUE.equals(request.privateContent());
    if (request.sourceTaskId() != null) {
      var source = jdbc.queryForList("select is_private from generation_tasks where id=? and user_id=? and deleted_at is null", request.sourceTaskId(),userId);
      if (source.isEmpty()) throw new TaskNotFoundException();
      privateContent |= Boolean.TRUE.equals(source.getFirst().get("is_private"));
    }
    var currentPrice=pricing==null?null:pricing.currentForTask();
    int imageCostPoints = currentPrice==null?1:currentPrice.pointsFor(effectiveResolution);
    if (request.pricingVersion()!=null && (currentPrice==null||!request.pricingVersion().equals(currentPrice.version())))
      throw new PricingChangedException();
    long points = Math.multiplyExact((long) request.imageCount(), imageCostPoints);
    if (account.availablePoints() < points) throw new InsufficientCreditsException();
    if (rateLimiter != null && !rateLimiter.tryAcquire(userId)) {
      throw new RateLimitExceededException(rateLimiter.retryAfter().toSeconds());
    }

    UUID taskId = UUID.randomUUID();
    UUID sessionId = request.sessionId() == null ? UUID.randomUUID() : request.sessionId();
    int session = jdbc.update("""
        insert into generation_sessions(id,user_id,title) values (?,?,?)
        on conflict (id) do update set title=generation_sessions.title
        where generation_sessions.user_id=excluded.user_id and generation_sessions.deleted_at is null
        """, sessionId, userId, request.prompt().trim().substring(0, Math.min(request.prompt().trim().length(), 40)));
    if (session != 1) throw new InvalidTaskException("会话不存在或不可用，请刷新后重试");
    jdbc.update("""
        insert into generation_tasks(
          id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,
          status,reserved_points,image_cost_points,reference_object_key,session_id,is_private,image_parameters,request_fingerprint
        ) values (?,?,?,?,?,?,?,'queued',?,?,?,?,?,?::jsonb,?)
        """, taskId, userId, idempotencyKey, request.prompt().trim(), effectiveRatio,
        effectiveResolution, request.imageCount(), points, imageCostPoints,
        referenceKey, sessionId, privateContent, parameterJson(imageParameters), fingerprint);
    if (!tagIds.isEmpty()) tagService.attach(taskId, tagIds);
    if (referenceKey != null) {
      int ownedReference = jdbc.update("""
          update generation_reference_uploads set expires_at=null
          where reference_key=? and user_id=? and deleted_at is null and (expires_at is null or expires_at>now())
          """, referenceKey, userId);
      if (ownedReference != 1) throw new ReferenceImageOwnershipException();
    }
    jdbc.update("""
        update credit_accounts
        set available_points=available_points-?, frozen_points=frozen_points+?, updated_at=now()
        where user_id=?
        """, points, points, userId);

    UUID transactionId = jdbc.queryForObject("""
        insert into credit_transactions(user_id,task_id,type,points,idempotency_key)
        values (?,?,'reserve',?,?) returning id
        """, UUID.class, userId, taskId, points, "task:" + taskId + ":reserve");
    allocateFifo(userId, transactionId, points);

    UUID eventId = UUID.randomUUID();
    jdbc.update("""
        insert into outbox_events(id,aggregate_type,aggregate_id,event_type,payload)
        values (?,'generation_task',?,'generation.task.queued',cast(? as jsonb))
        """, eventId, taskId, payload(taskId, userId));
    return require(userId, taskId);
  }

  @Transactional
  public void recycle(UUID userId, UUID taskId) {
    var rows=jdbc.queryForList("select id from generation_tasks where id=? and user_id=? for update",taskId,userId);
    if(rows.isEmpty()) throw new TaskNotFoundException();
    jdbc.update("update generation_tasks set deleted_at=coalesce(deleted_at,now()) where id=?",taskId);
    if(lifecycle!=null) lifecycle.requestTask(taskId);
  }

  @Transactional
  public TaskView privacy(UUID userId, UUID taskId, Boolean privateContent) {
    if(privateContent==null) throw new InvalidTaskException("必须指定隐私状态");
    var rows=jdbc.queryForList("select is_private from generation_tasks where id=? and user_id=? and deleted_at is null for update",taskId,userId);
    if(rows.isEmpty()) throw new TaskNotFoundException();
    boolean previous=Boolean.TRUE.equals(rows.getFirst().get("is_private"));
    if(previous!=privateContent) {
      int removed=privateContent ? jdbc.update("delete from inspiration_items where asset_id in(select id from generation_assets where task_id=?)",taskId) : 0;
      jdbc.update("update generation_tasks set is_private=?,updated_at=now() where id=?",privateContent,taskId);
      jdbc.update("insert into generation_privacy_audits(task_id,user_id,is_private,removed_inspirations) values(?,?,?,?)",taskId,userId,privateContent,removed);
    }
    return require(userId,taskId);
  }

  public TaskView require(UUID userId, UUID taskId) {
    try {
      return jdbc.queryForObject("""
          select t.id,t.status,t.prompt,t.aspect_ratio,t.resolution,t.image_count,t.reserved_points,
                 charged_points,reference_object_key,image_parameters::text image_parameters,created_at,updated_at,session_id,is_private,
                 r.deadline_at,(select sum(c.points) from credit_transactions c where c.task_id=t.id and c.type='release') released_points,
                 coalesce((select jsonb_agg(tt.tag_id order by tt.tag_id) from generation_task_tags tt where tt.task_id=t.id),'[]'::jsonb)::text tag_ids,
                 coalesce((select jsonb_agg(jsonb_build_object('id',tt.tag_id,'name',it.name,'slug',it.slug) order by tt.tag_id)
                   from generation_task_tags tt join inspiration_tags it on it.id=tt.tag_id where tt.task_id=t.id),'[]'::jsonb)::text tag_details
          from generation_tasks t left join generation_reconciliations r on r.task_id=t.id
          where id=? and user_id=? and deleted_at is null
          """, (rs, row) -> taskView(rs), taskId, userId);
    } catch (EmptyResultDataAccessException missing) {
      throw new TaskNotFoundException();
    }
  }

  public List<TaskView> list(UUID userId) {
    return jdbc.query("""
        select t.id,t.status,t.prompt,t.aspect_ratio,t.resolution,t.image_count,t.reserved_points,
               charged_points,reference_object_key,image_parameters::text image_parameters,created_at,updated_at,session_id,is_private,
               r.deadline_at,(select sum(c.points) from credit_transactions c where c.task_id=t.id and c.type='release') released_points,
               coalesce((select jsonb_agg(tt.tag_id order by tt.tag_id) from generation_task_tags tt where tt.task_id=t.id),'[]'::jsonb)::text tag_ids,
               coalesce((select jsonb_agg(jsonb_build_object('id',tt.tag_id,'name',it.name,'slug',it.slug) order by tt.tag_id)
                 from generation_task_tags tt join inspiration_tags it on it.id=tt.tag_id where tt.task_id=t.id),'[]'::jsonb)::text tag_details
        from generation_tasks t left join generation_reconciliations r on r.task_id=t.id
        where user_id=? and deleted_at is null order by created_at desc, id desc
        """, (rs, row) -> taskView(rs), userId);
  }

  private TaskView findByIdempotencyKey(UUID userId, String key) {
    List<UUID> ids = jdbc.query(
        "select id from generation_tasks where user_id=? and idempotency_key=? and deleted_at is null",
        (rs, row) -> rs.getObject(1, UUID.class), userId, key);
    return ids.isEmpty() ? null : require(userId, ids.getFirst());
  }

  private void allocateFifo(UUID userId, UUID transactionId, long requestedPoints) {
    List<Grant> grants = jdbc.query("""
        select g.id,
          g.granted_points - g.consumed_points - g.refund_held_points - g.refunded_points - coalesce((
            select sum(ca.points)
            from credit_allocations ca
            join credit_transactions ct on ct.id=ca.transaction_id and ct.type='reserve'
            join generation_tasks gt on gt.id=ct.task_id
            where ca.grant_id=g.id and gt.status in ('queued','running','reviewing','reconciliation_required')
          ),0) as available
        from credit_grants g
        left join subscriptions s on s.id=g.subscription_id
        where g.user_id=? and (g.source in ('admin_recharge','refund') or s.status='active'
          or (g.source='reward' and exists (select 1 from credit_rewards r
              where r.grant_id=g.id and r.user_id=g.user_id and r.expires_at>now())))
        order by g.created_at,g.id
        """, (rs, row) -> new Grant(rs.getObject(1, UUID.class), rs.getLong(2)), userId);
    long remaining = requestedPoints;
    for (Grant grant : grants) {
      long allocated = Math.min(remaining, Math.max(0, grant.availablePoints()));
      if (allocated > 0) {
        jdbc.update("insert into credit_allocations(transaction_id,grant_id,points) values (?,?,?)",
            transactionId, grant.id(), allocated);
        remaining -= allocated;
      }
      if (remaining == 0) break;
    }
    if (remaining != 0) throw new CreditLedgerInconsistentException();
  }

  private void validate(String key, CreateTask request) {
    if (key == null || key.isBlank() || key.length() > 128 || request == null
        || request.prompt() == null || request.prompt().isBlank()
        || !GptImage2Parameters.RESOLUTIONS.contains(request.resolution())
        || request.imageCount() < 1 || request.imageCount() > 8
        || (request.pricingVersion()!=null && request.pricingVersion().length()>100)
        || (request.referenceObjectKey() != null && !validReferenceKey(request.referenceObjectKey()))) {
      throw new InvalidTaskException();
    }
    if (request.prompt().length() > MAX_PROMPT_LENGTH) throw new PromptTooLongException();
  }

  private void validateReferenceOwnership(UUID userId, String referenceKey) {
    if (referenceKey == null) return;
    List<UUID> owned = jdbc.query("""
        select id from generation_reference_uploads
        where reference_key=? and user_id=? and deleted_at is null and (expires_at is null or expires_at>now())
        """, (rs,row)->rs.getObject(1,UUID.class), referenceKey, userId);
    if (owned.isEmpty()) throw new ReferenceImageOwnershipException();
  }

  private TaskView taskView(java.sql.ResultSet rs) throws java.sql.SQLException {
    String ratio = rs.getString("aspect_ratio");
    String resolution = rs.getString("resolution");
    String raw = rs.getString("image_parameters");
    ImageParameters parameters;
    try {
      if (raw == null) {
        var legacy = GptImage2Parameters.normalize(ratio, resolution, null, null, null, null);
        parameters = new ImageParameters(legacy.size(), legacy.quality(), legacy.outputFormat(), legacy.outputCompression(), legacy.background());
      } else {
        parameters = json.readValue(raw, ImageParameters.class);
      }
    } catch (Exception invalid) { throw new IllegalStateException("Invalid saved generation parameters", invalid); }
    OffsetDateTime deadline = rs.getObject("deadline_at",OffsetDateTime.class);
    return new TaskView(rs.getObject("id",UUID.class),rs.getString("status"),rs.getString("prompt"),ratio,resolution,
        rs.getInt("image_count"),rs.getLong("reserved_points"),rs.getLong("charged_points"),rs.getString("reference_object_key"),
        rs.getObject("created_at",OffsetDateTime.class).toInstant(),rs.getObject("updated_at",OffsetDateTime.class).toInstant(),
        rs.getObject("session_id",UUID.class),rs.getBoolean("is_private"),parameters,raw != null,
        deadline == null ? null : deadline.toInstant(),rs.getLong("released_points"), parseTagIds(rs.getString("tag_ids")), parseTagDetails(rs.getString("tag_details")));
  }

  private List<UUID> parseTagIds(String raw) {
    if (raw == null || raw.isBlank() || "[]".equals(raw.trim())) return List.of();
    try { return json.readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<List<UUID>>() {}); }
    catch (Exception invalid) { throw new IllegalStateException("Invalid saved generation tags", invalid); }
  }
  private List<GenerationTagService.TagView> parseTagDetails(String raw) {
    if (raw == null || raw.isBlank() || "[]".equals(raw.trim())) return List.of();
    try { return json.readValue(raw, new com.fasterxml.jackson.core.type.TypeReference<List<GenerationTagService.TagView>>() {}); }
    catch (Exception invalid) { throw new IllegalStateException("Invalid saved generation tag details", invalid); }
  }

  private String parameterJson(GptImage2Parameters.Parameters parameters) {
    try { return json.writeValueAsString(new ImageParameters(parameters.size(),parameters.quality(),parameters.outputFormat(),parameters.outputCompression(),parameters.background())); }
    catch (JsonProcessingException impossible) { throw new IllegalStateException("Unable to encode image parameters", impossible); }
  }

  private String requestFingerprint(CreateTask request, String ratio, String resolution, GptImage2Parameters.Parameters parameters) {
    var values = new LinkedHashMap<String,Object>();
    values.put("prompt",request.prompt().trim()); values.put("aspectRatio",ratio); values.put("resolution",resolution);
    values.put("imageCount",request.imageCount()); values.put("referenceObjectKey",normalizedReference(request.referenceObjectKey()));
    values.put("sessionId",request.sessionId()); values.put("privateContent",Boolean.TRUE.equals(request.privateContent()));
    values.put("sourceTaskId",request.sourceTaskId()); values.put("pricingVersion",request.pricingVersion());
    values.put("imageParameters",parameters);
    try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(values))); }
    catch (Exception impossible) { throw new IllegalStateException("Unable to fingerprint generation request", impossible); }
  }

  private String normalizedReference(String reference) {
    return reference == null || reference.isBlank() ? null : reference.trim();
  }

  /** Only object keys issued by the reference-upload flow may be attached to a task. */
  private boolean validReferenceKey(String reference) {
    String key = reference.trim();
    return key.matches("reference/[0-9a-fA-F-]{36}");
  }

  private String payload(UUID taskId, UUID userId) {
    try {
      return json.writeValueAsString(Map.of("taskId", taskId, "userId", userId));
    } catch (JsonProcessingException impossible) {
      throw new IllegalStateException("Unable to encode task event", impossible);
    }
  }

  private record Account(long availablePoints, long frozenPoints) {}
  private record Grant(UUID id, long availablePoints) {}
  public record CreateTask(String prompt, String aspectRatio, String resolution,
                           int imageCount, String referenceObjectKey, UUID sessionId, String pricingVersion,
                           Boolean privateContent, UUID sourceTaskId, String quality, String outputFormat,
                           Integer outputCompression, String background, List<UUID> tagIds) {
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey,UUID sessionId,String pricingVersion,Boolean privateContent,UUID sourceTaskId,String quality,String outputFormat,Integer outputCompression,String background) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,sessionId,pricingVersion,privateContent,sourceTaskId,quality,outputFormat,outputCompression,background,null);
    }
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey,UUID sessionId,String pricingVersion,Boolean privateContent,UUID sourceTaskId) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,sessionId,pricingVersion,privateContent,sourceTaskId,null,null,null,null,null);
    }
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey,UUID sessionId,String pricingVersion) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,sessionId,pricingVersion,null,null,null,null,null,null,null);
    }
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey,UUID sessionId) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,sessionId,null,null,null,null,null,null,null,null);
    }
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,null,null,null,null,null,null,null,null,null);
    }
  }
  public record ImageParameters(String size, String quality, String outputFormat, Integer outputCompression, String background) {}
  public record TaskView(UUID id, String status, String prompt, String aspectRatio,
                         String resolution, int imageCount, long reservedPoints,
                         long chargedPoints, String referenceObjectKey,
                         Instant createdAt, Instant updatedAt, UUID sessionId, boolean privateContent,
                         ImageParameters imageParameters, boolean hasImageParameters,
                         Instant reconciliationDeadline, long releasedPoints, List<UUID> tagIds,
                         List<GenerationTagService.TagView> tags) {}
  public static class InvalidTaskException extends RuntimeException {
    public InvalidTaskException() { super("生成参数无效"); }
    public InvalidTaskException(String message) { super(message); }
  }
  public static class PromptTooLongException extends RuntimeException {
    public PromptTooLongException() { super("提示词过长，最多支持 " + MAX_PROMPT_LENGTH + " 个字符"); }
  }
  public static class InsufficientCreditsException extends RuntimeException {}
  public static class PricingChangedException extends RuntimeException {}
  public static class IdempotencyConflictException extends RuntimeException {}
  public static class TagIdempotencyConflictException extends RuntimeException {}
  public static class ReferenceImageOwnershipException extends RuntimeException {}
  public static class RateLimitExceededException extends RuntimeException {
    private final long retryAfterSeconds;
    public RateLimitExceededException(long retryAfterSeconds) {
      super("生成请求过于频繁，请稍后重试");
      this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }
    public long retryAfterSeconds() { return retryAfterSeconds; }
  }
  public static class AccountUnavailableException extends RuntimeException {}
  public static class CreditLedgerInconsistentException extends RuntimeException {}
  public static class TaskNotFoundException extends RuntimeException {}
}
