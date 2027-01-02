package com.dreamspace.user.generation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.dreamspace.shared.images.ImageCatalog;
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
  public static final int MAX_PROMPT_LENGTH = com.dreamspace.shared.images.ImageProfile.DEFAULT_PROMPT_LENGTH;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final ImagePricingService pricing;
  private final GenerationRateLimiter rateLimiter;
  private final com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle;
  private final GenerationOptionsService options;
  private final GenerationTagService tagService;
  private final ImageQuoteService quotes;
  private final VideoQuoteService videos;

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
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing,
      GenerationRateLimiter rateLimiter, com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle,
      GenerationOptionsService options, GenerationTagService tagService) {
    this(jdbc,json,pricing,rateLimiter,lifecycle,options,tagService,null,null);
  }
  @Autowired
  public GenerationTaskService(JdbcTemplate jdbc, ObjectMapper json, ImagePricingService pricing,
      GenerationRateLimiter rateLimiter, com.dreamspace.shared.storage.GenerationAssetLifecycle lifecycle,
      GenerationOptionsService options, GenerationTagService tagService, ImageQuoteService quotes, VideoQuoteService videos) {
    this.videos=videos;
    this.quotes=quotes;
    this.jdbc = jdbc; this.json = json; this.pricing = pricing; this.rateLimiter = rateLimiter;
    this.lifecycle=lifecycle; this.options=options; this.tagService=tagService;
  }

  @Transactional
  public TaskView create(UUID userId, String idempotencyKey, CreateTask request) {
    validate(idempotencyKey, request);
    List<UUID> tagIds=GenerationTagService.normalize(request.tagIds());
    boolean selected=request.selected();
    var references=ImageQuoteService.referenceList(normalizedReference(request.referenceObjectKey()),request.referenceObjectKeys());
    String referenceKey=references.size()==1?references.getFirst():null;
    String effectiveRatio=null;
    String effectiveResolution=request.resolution();
    ImageParameters imageParameters=null;
    final String fingerprint;
    if (selected) {
      // Independent of any live model, price or cached quote; retries must replay after changes.
      fingerprint=hashRequest(request);
    } else {
      effectiveRatio = PromptAspectRatio.resolve(request.prompt(), request.aspectRatio());
      try {
        var legacy=GptImage2Parameters.normalize(effectiveRatio,request.resolution(),request.quality(),
            request.outputFormat(),request.outputCompression(),request.background());
        imageParameters=new ImageParameters(legacy.size(),legacy.quality(),legacy.outputFormat(),legacy.outputCompression(),legacy.background());
        fingerprint=requestFingerprint(request,effectiveRatio,effectiveResolution,legacy);
      } catch (IllegalArgumentException invalid) { throw new InvalidTaskException(invalid.getMessage()); }
    }
    Account account=lockAccount(userId);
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
    ImageCatalog.Offer offer=null;
    ImageQuoteService.Price lockedPrice;
    if (selected) {
      if (quotes==null) throw new GenerationOptionsService.ModelUnavailableException();
      if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from generation_tasks where image_quote_id=? and user_id=?)",Boolean.class,request.quoteId(),userId)))
        throw new ImageQuoteService.SelectionChangedException("QUOTE_USED","这份报价已用于一个任务，请重新报价");
      var admission=quotes.accept(userId,request.quoteInput(),request.quoteId());
      offer=admission.offer();
      var terms=admission.terms();
      effectiveRatio=terms.ratio();
      effectiveResolution=terms.resolution();
      imageParameters=terms.parameters();
      lockedPrice=terms.price();
    } else {
      if (quotes!=null) {
        offer=quotes.legacy(true);
        if (offer==null) throw new GenerationOptionsService.ModelUnavailableException();
        if (referenceKey!=null && !offer.reference()) throw new GenerationOptionsService.ReferenceImageUnavailableException();
      } else if (options != null) options.requireRoute(referenceKey != null);
      validateReferenceOwnership(userId,referenceKey);
      var currentPrice=pricing==null?null:pricing.currentForTask();
      if (request.pricingVersion()!=null && (currentPrice==null || !request.pricingVersion().equals(currentPrice.version())))
        throw new PricingChangedException();
      lockedPrice=ImageQuoteService.systemPrice(currentPrice,referenceKey==null?"text":"reference",effectiveResolution,request.imageCount());
    }

    boolean privateContent = privacyForCreation(userId,request.privateContent(),request.sourceTaskId());
    int imageCostPoints=lockedPrice.points();
    long points=lockedPrice.total();
    UUID taskId = UUID.randomUUID();
    UUID sessionId = prepare(userId,account,points,request.sessionId(),request.prompt());
    jdbc.update("""
        insert into generation_tasks(
          id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,
          status,reserved_points,image_cost_points,reference_object_key,session_id,is_private,image_parameters,request_fingerprint,
          image_publication_id,image_publication_version,image_model_name,image_quote_id,image_pricing_snapshot,reference_count,per_image
        ) values (?,?,?,?,?,?,?,'queued',?,?,?,?,?,?::jsonb,?,?,?,?,?,?::jsonb,?,?)
        """, taskId, userId, idempotencyKey, request.prompt().trim(), effectiveRatio,
        effectiveResolution, request.imageCount(), points, imageCostPoints,
        referenceKey, sessionId, privateContent, encode(imageParameters), fingerprint,
        offer==null?null:offer.id(),offer==null?null:offer.version(),offer==null?null:offer.name(),request.quoteId(),
        offer==null?null:encode(lockedPrice),references.size(),sequential(offer));
    if (sequential(offer)) {
      jdbc.update("insert into generation_image_units(task_id,unit_index) select ?,i from generate_series(0,?) i",
          taskId,request.imageCount()-1);
    }
    if (!tagIds.isEmpty()) tagService.attach(taskId, tagIds);
    return reserve(userId,taskId,points,references,"generation.task.queued");
  }

  private Account lockAccount(UUID userId) {
    Account account;
    try {
      account = jdbc.queryForObject(
          "select available_points, frozen_points from credit_accounts where user_id=? for update",
          (rs, row) -> new Account(rs.getLong(1), rs.getLong(2)), userId);
    } catch (EmptyResultDataAccessException missing) {
      throw new AccountUnavailableException();
    }
    return account;
  }

  private UUID prepare(UUID userId,Account account,long points,UUID requested,String prompt) {
    if (account.availablePoints() < points) throw new InsufficientCreditsException();
    if (rateLimiter != null && !rateLimiter.tryAcquire(userId)) {
      throw new RateLimitExceededException(rateLimiter.retryAfter().toSeconds());
    }

    UUID sessionId = requested == null ? UUID.randomUUID() : requested;
    int session = jdbc.update("""
        insert into generation_sessions(id,user_id,title) values (?,?,?)
        on conflict (id) do update set title=generation_sessions.title
        where generation_sessions.user_id=excluded.user_id and generation_sessions.deleted_at is null
        """, sessionId, userId, prompt.trim().substring(0, Math.min(prompt.trim().length(), 40)));
    if (session != 1) throw new InvalidTaskException("会话不存在或不可用，请刷新后重试");
    return sessionId;
  }

  private boolean privacyForCreation(UUID userId, Boolean requested, UUID sourceTaskId) {
    if (sourceTaskId == null) return Boolean.TRUE.equals(requested);
    var source = jdbc.queryForList("select is_private from generation_tasks where id=? and user_id=? and deleted_at is null for share", sourceTaskId,userId);
    if (source.isEmpty()) throw new TaskNotFoundException();
    return Boolean.TRUE.equals(requested) || Boolean.TRUE.equals(source.getFirst().get("is_private"));
  }

  @Transactional
  public TaskView createVideo(UUID userId,String key,VideoQuoteService.Create request) {
    if (key==null || key.isBlank() || key.length()>128 || request==null || request.quoteId()==null
        || request.prompt()==null || request.prompt().isBlank()) throw new InvalidTaskException();
    String fingerprint=hashRequest(request);
    var account=lockAccount(userId);
    TaskView existing=findByIdempotencyKey(userId,key);
    if (existing!=null) {
      if (!"video".equals(existing.mediaType()) || !fingerprint.equals(jdbc.queryForObject(
          "select request_fingerprint from generation_tasks where id=?",String.class,existing.id())))
        throw new IdempotencyConflictException();
      return existing;
    }
    if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select from generation_tasks where video_quote_id=? and user_id=?)",
        Boolean.class,request.quoteId(),userId)))
      throw new ImageQuoteService.SelectionChangedException("QUOTE_USED","此报价已用于一个视频任务，请重新报价");
    var order=videos.accept(userId,request);
    var offer=order.offer();
    long points=order.parameters().total();
    UUID taskId=UUID.randomUUID();
    UUID session=prepare(userId,account,points,request.sessionId(),request.prompt());
    String reference=request.referenceObjectKey();
    jdbc.update("""
        insert into generation_tasks(id,user_id,idempotency_key,prompt,aspect_ratio,resolution,image_count,
          status,reserved_points,image_cost_points,reference_object_key,session_id,is_private,request_fingerprint,
          media_type,video_publication_id,video_publication_version,video_quote_id,video_model_name,video_parameters,
          reference_count,clip_count,duration_seconds)
        values (?,?,?,?,?,?,null,'queued',?,null,?,?,?,?,'video',?,?,?,?,?::jsonb,?,1,?)
        """,taskId,userId,key,request.prompt().trim(),request.aspectRatio(),request.resolution(),points,reference,
        session,privacyForCreation(userId,request.privateContent(),request.sourceTaskId()),fingerprint,offer.id(),offer.version(),request.quoteId(),offer.config().name(),encode(order.parameters()),
        reference==null?0:1,request.durationSeconds());
    if (jdbc.update("""
        insert into video_jobs(task_id,publication_id,version,node_id)
          select ?,publication_id,version,id from video_publication_nodes
          where publication_id=? and version=? and role='primary' and revoked_at is null for share
        """,taskId,offer.id(),offer.version())!=1) throw new GenerationOptionsService.ModelUnavailableException();
    videos.attach(userId,taskId,order.materials());
    jdbc.update("""
        insert into video_job_events(task_id,node_id,stage,action,actor)
          select task_id,node_id,stage,'reserve',? from video_jobs where task_id=?
        """,userId.toString(),taskId);
    return reserve(userId,taskId,points,reference==null?List.of():List.of(reference),"generation.video.queued");
  }

  private TaskView reserve(UUID userId,UUID taskId,long points,List<String> references,String event) {
    if (!references.isEmpty()) {
      String[] keys=references.toArray(String[]::new);
      int owned=jdbc.update("""
          update generation_reference_uploads set expires_at=null
          where reference_key=any(?::varchar[]) and user_id=? and deleted_at is null and (expires_at is null or expires_at>now())
          """,keys,userId);
      if (owned!=references.size()) throw new ReferenceImageOwnershipException();
      int attached=jdbc.update("""
          insert into generation_task_references(task_id,user_id,position,reference_count,upload_id)
          select ?,user_id,array_position(?::varchar[],reference_key),?,id
          from generation_reference_uploads where user_id=? and reference_key=any(?::varchar[]) and deleted_at is null
          """,taskId,keys,references.size(),userId,keys);
      if (attached!=owned) throw new ReferenceImageOwnershipException();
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
        values (?,'generation_task',?,?,cast(? as jsonb))
        """, eventId, taskId, event, payload(taskId, userId));
    return require(userId, taskId);
  }

  private static boolean sequential(ImageCatalog.Offer offer) {
    return offer!=null && !offer.legacy() && offer.profile().sequential();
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
    var rows=jdbc.queryForList("select is_private,media_type from generation_tasks where id=? and user_id=? and deleted_at is null for update",taskId,userId);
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
               coalesce(t.reference_count,case when t.reference_object_key is null then 0 else 1 end) as ref_count,
               case when t.reference_count is null then null else
                 array(select u.reference_key from generate_series(1,t.reference_count) pos
                       left join generation_task_references b on b.task_id=t.id and b.position=pos
                       left join generation_reference_uploads u on u.id=b.upload_id and u.user_id=t.user_id and u.deleted_at is null
                       order by pos) end as ref_keys,
                 coalesce(t.video_publication_id,t.image_publication_id) image_publication_id,
               coalesce(t.video_publication_version,t.image_publication_version) image_publication_version,
               coalesce(t.video_model_name,t.image_model_name) image_model_name,coalesce(t.video_quote_id,t.image_quote_id) image_quote_id,
               t.image_pricing_snapshot::text image_price,t.media_type,t.video_parameters::text,
               (select j.stage from video_jobs j where j.task_id=t.id) video_stage,
               case when t.per_image then array(
                 select case when u.state='stored' and t.status not in ('running','queued','reconciliation_required')
                   then coalesce(a.review_status,'pending') else u.state end
                 from generation_image_units u left join generation_assets a
                   on a.task_id=u.task_id and a.asset_index=u.unit_index
                 where u.task_id=t.id order by u.unit_index) end as units,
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
               coalesce(t.reference_count,case when t.reference_object_key is null then 0 else 1 end) as ref_count,
               case when t.reference_count is null then null else
                 array(select u.reference_key from generate_series(1,t.reference_count) pos
                       left join generation_task_references b on b.task_id=t.id and b.position=pos
                       left join generation_reference_uploads u on u.id=b.upload_id and u.user_id=t.user_id and u.deleted_at is null
                       order by pos) end as ref_keys,
               coalesce(t.video_publication_id,t.image_publication_id) image_publication_id,
               coalesce(t.video_publication_version,t.image_publication_version) image_publication_version,
               coalesce(t.video_model_name,t.image_model_name) image_model_name,coalesce(t.video_quote_id,t.image_quote_id) image_quote_id,
               t.image_pricing_snapshot::text image_price,t.media_type,t.video_parameters::text,
               (select j.stage from video_jobs j where j.task_id=t.id) video_stage,
               case when t.per_image then array(
                 select case when u.state='stored' and t.status not in ('running','queued','reconciliation_required')
                   then coalesce(a.review_status,'pending') else u.state end
                 from generation_image_units u left join generation_assets a
                   on a.task_id=u.task_id and a.asset_index=u.unit_index
                 where u.task_id=t.id order by u.unit_index) end as units,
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
        "select id from generation_tasks where user_id=? and idempotency_key=?",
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
        || request.resolution()==null || (request.referenceObjectKeys()!=null && !request.selected())
        || (!request.selected() && !GptImage2Parameters.RESOLUTIONS.contains(request.resolution()))
        || request.imageCount() < 1 || request.imageCount() > 8
        || (request.pricingVersion()!=null && request.pricingVersion().length()>100)
        || (request.referenceObjectKey() != null && !validReferenceKey(request.referenceObjectKey()))) {
      throw new InvalidTaskException();
    }
    if (request.selected() && (request.modelId()==null || !ImageQuoteService.validToken(request.modelVersion())
        || !("text".equals(request.mode()) || "reference".equals(request.mode())) || request.quoteId()==null || request.pricingVersion()!=null
        || request.aspectRatio()==null || request.aspectRatio().length()>10 || request.resolution().length()>4))
      throw new InvalidTaskException("请提交所选图片模型、版本、模式和有效报价");
    if (request.prompt().length() > MAX_PROMPT_LENGTH) throw new PromptTooLongException();
  }

  private void validateReferenceOwnership(UUID userId, String referenceKey) {
    if (referenceKey == null) return;
    List<UUID> owned = jdbc.query("""
        select id from generation_reference_uploads
        where reference_key=? and user_id=? and deleted_at is null and (expires_at is null or expires_at>now()) for update
        """, (rs,row)->rs.getObject(1,UUID.class), referenceKey, userId);
    if (owned.isEmpty()) throw new ReferenceImageOwnershipException();
  }

  private TaskView taskView(java.sql.ResultSet rs) throws java.sql.SQLException {
    String ratio = rs.getString("aspect_ratio");
    String resolution = rs.getString("resolution");
    String raw = rs.getString("image_parameters");
    ImageParameters parameters=null;
    VideoQuoteService.Parameters clip=null;
    try {
      if ("video".equals(rs.getString("media_type"))) {
        clip=json.readValue(rs.getString("video_parameters"),VideoQuoteService.Parameters.class);
      } else if (raw == null) {
        var legacy = GptImage2Parameters.normalize(ratio, resolution, null, null, null, null);
        parameters = new ImageParameters(legacy.size(), legacy.quality(), legacy.outputFormat(), legacy.outputCompression(), legacy.background());
      } else {
        parameters = json.readValue(raw, ImageParameters.class);
      }
    } catch (Exception invalid) { throw new IllegalStateException("Invalid saved generation parameters", invalid); }
    OffsetDateTime deadline = rs.getObject("deadline_at",OffsetDateTime.class);
    String price=rs.getString("image_price");
    var ordered=rs.getArray("ref_keys");
    List<String> refs=ordered!=null?java.util.Arrays.asList((String[])ordered.getArray()):
        rs.getString("reference_object_key")==null?List.of():List.of(rs.getString("reference_object_key"));
    var units=rs.getArray("units");
    return new TaskView(rs.getObject("id",UUID.class),rs.getString("status"),rs.getString("prompt"),ratio,resolution,
        rs.getInt("image_count"),rs.getLong("reserved_points"),rs.getLong("charged_points"),rs.getString("reference_object_key"),
        rs.getObject("created_at",OffsetDateTime.class).toInstant(),rs.getObject("updated_at",OffsetDateTime.class).toInstant(),
        rs.getObject("session_id",UUID.class),rs.getBoolean("is_private"),parameters,raw != null,
        deadline == null ? null : deadline.toInstant(),rs.getLong("released_points"), parseTagIds(rs.getString("tag_ids")), parseTagDetails(rs.getString("tag_details")),
        rs.getObject("image_publication_id",UUID.class),rs.getObject("image_publication_version",Integer.class),rs.getString("image_model_name"),
        readPrice(price),rs.getObject("image_quote_id",UUID.class),refs,rs.getInt("ref_count"),units==null?List.of():List.of((String[])units.getArray()),
        clip==null?"image":"video",clip,rs.getString("video_stage"));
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

  private ImageQuoteService.Price readPrice(String raw) {
    if (raw==null) return null;
    try { return json.readValue(raw,ImageQuoteService.Price.class); }
    catch (JsonProcessingException invalid) { throw new IllegalStateException("Invalid saved image pricing",invalid); }
  }

  private String encode(Object value) {
    try { return json.writeValueAsString(value); }
    catch (JsonProcessingException impossible) { throw new IllegalStateException("Unable to encode generation details",impossible); }
  }

  private String requestFingerprint(CreateTask request, String ratio, String resolution, GptImage2Parameters.Parameters parameters) {
    var values = new LinkedHashMap<String,Object>();
    values.put("prompt",request.prompt().trim()); values.put("aspectRatio",ratio); values.put("resolution",resolution);
    values.put("imageCount",request.imageCount()); values.put("referenceObjectKey",normalizedReference(request.referenceObjectKey()));
    values.put("sessionId",request.sessionId()); values.put("privateContent",Boolean.TRUE.equals(request.privateContent()));
    values.put("sourceTaskId",request.sourceTaskId()); values.put("pricingVersion",request.pricingVersion());
    values.put("imageParameters",parameters);
    return hashRequest(values);
  }

  private String hashRequest(Object request) {
    try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request))); }
    catch (Exception impossible) { throw new IllegalStateException("Unable to fingerprint generation request", impossible); }
  }

  private String normalizedReference(String reference) {
    return reference == null || reference.isBlank() ? null : reference.trim();
  }

  /** Only object keys issued by the reference-upload flow may be attached to a task. */
  static boolean validReferenceKey(String reference) {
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
                           Integer outputCompression, String background, List<UUID> tagIds,
                           UUID modelId,String modelVersion,String mode,UUID quoteId,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           List<String> referenceObjectKeys) {
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey,UUID sessionId,
        String pricingVersion,Boolean privateContent,UUID sourceTaskId,String quality,String outputFormat,Integer outputCompression,
        String background,List<UUID> tagIds,UUID modelId,String modelVersion,String mode,UUID quoteId) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,sessionId,pricingVersion,privateContent,sourceTaskId,
          quality,outputFormat,outputCompression,background,tagIds,modelId,modelVersion,mode,quoteId,null);
    }
    public CreateTask(String prompt,String aspectRatio,String resolution,int imageCount,String referenceObjectKey,UUID sessionId,String pricingVersion,
        Boolean privateContent,UUID sourceTaskId,String quality,String outputFormat,Integer outputCompression,String background,List<UUID> tagIds) {
      this(prompt,aspectRatio,resolution,imageCount,referenceObjectKey,sessionId,pricingVersion,privateContent,sourceTaskId,quality,outputFormat,
          outputCompression,background,tagIds,null,null,null,null);
    }
    boolean selected() { return modelId!=null || modelVersion!=null || mode!=null || quoteId!=null; }
    ImageQuoteService.Input quoteInput() {
      return new ImageQuoteService.Input(modelId,modelVersion,mode,prompt,aspectRatio,resolution,imageCount,referenceObjectKey,
          quality,outputFormat,outputCompression,background,referenceObjectKeys);
    }
    @Override public String toString() { return "CreateImageTask[modelId="+modelId+"]"; }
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
  public record ImageParameters(String size, String quality, String outputFormat, Integer outputCompression, String background,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      String selectedAspectRatio,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      String ratioSource) {
    public ImageParameters(String size,String quality,String outputFormat,Integer outputCompression,String background) {
      this(size,quality,outputFormat,outputCompression,background,null,null);
    }
  }
  public record TaskView(UUID id, String status, String prompt, String aspectRatio,
                         String resolution, int imageCount, long reservedPoints,
                         long chargedPoints, String referenceObjectKey,
                         Instant createdAt, Instant updatedAt, UUID sessionId, boolean privateContent,
                         ImageParameters imageParameters, boolean hasImageParameters,
                         Instant reconciliationDeadline, long releasedPoints, List<UUID> tagIds,
                         List<GenerationTagService.TagView> tags,UUID modelId,Integer publicationVersion,String modelName,
                         ImageQuoteService.Price imagePrice,UUID quoteId,List<String> referenceObjectKeys,int referenceCount,
                         List<String> units,String mediaType,VideoQuoteService.Parameters videoParameters,String videoStage) {}
  public static class InvalidTaskException extends RuntimeException {
    public InvalidTaskException() { super("生成参数无效"); }
    public InvalidTaskException(String message) { super(message); }
  }
  public static class PromptTooLongException extends RuntimeException {
    private final int limit;
    public PromptTooLongException() { this(MAX_PROMPT_LENGTH); }
    public PromptTooLongException(int limit) {
      super("提示词过长，最多支持 " + limit + " 个字符");
      this.limit=limit;
    }
    public int limit() { return limit; }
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
