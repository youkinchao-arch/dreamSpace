package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.credits.GenerationReviewPolicy;
import com.dreamspace.shared.queue.ConsumerLease;
import com.dreamspace.shared.queue.DurableInbox;
import com.dreamspace.shared.queue.StreamPublisher;
import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.storage.ObjectStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Autowired;
import com.dreamspace.shared.operations.OperationsJobRunRecorder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class GenerationTaskConsumer {
  private static final String CONSUMER = "generation-worker";
  private static final Logger log = LoggerFactory.getLogger(GenerationTaskConsumer.class);
  private final StreamPublisher streams;
  private final ConsumerLease leases;
  private final DurableInbox inbox;
  private final GenerationConcurrencyGate concurrencyGate;
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final ImageProvider provider;
  private final ObjectStorage storage;
  private final CredentialCipher cipher;
  private final GenerationSettlementService settlement;
  private final ExecutorService taskWorkers;
  private final Semaphore workerSlots;
  private volatile OperationsJobRunRecorder jobs = OperationsJobRunRecorder.disabled();
  private final java.util.Set<String> inFlightRecords = ConcurrentHashMap.newKeySet();

  @Autowired
  public GenerationTaskConsumer(StreamPublisher streams, ConsumerLease leases, DurableInbox inbox,
      JdbcTemplate jdbc, ObjectMapper json, ImageProvider provider, ObjectStorage storage,
      @Value("${dream-space.admin.credential-encryption-key:}") String secret,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousKeys,
      @Value("${QUEUE_WORKER_CONCURRENCY:${dream-space.queue.worker-concurrency:${dream-space.concurrency.per-node:4}}}") int workerConcurrency,
      @Value("${CONCURRENCY_PER_USER:2}") int perUserConcurrency,
      @Value("${CONCURRENCY_PER_NODE:8}") int perNodeConcurrency,
      @Value("${CONCURRENCY_PLATFORM:32}") int platformConcurrency) {
    this(streams, leases, inbox, jdbc, json, provider, storage, new CredentialCipher(secret, previousKeys),
        new GenerationSettlementService(jdbc),
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())), workerConcurrency,
        perUserConcurrency, perNodeConcurrency, platformConcurrency);
  }

  GenerationTaskConsumer(StreamPublisher streams, ConsumerLease leases, DurableInbox inbox,
      JdbcTemplate jdbc, ObjectMapper json, ImageProvider provider, ObjectStorage storage,
      CredentialCipher cipher, GenerationSettlementService settlement, TransactionTemplate tx) {
    this(streams, leases, inbox, jdbc, json, provider, storage, cipher, settlement, tx, 1, 0, 0, 0);
  }

  GenerationTaskConsumer(StreamPublisher streams, ConsumerLease leases, DurableInbox inbox,
      JdbcTemplate jdbc, ObjectMapper json, ImageProvider provider, ObjectStorage storage,
      CredentialCipher cipher, GenerationSettlementService settlement, TransactionTemplate tx,
      int workerConcurrency) {
    this(streams, leases, inbox, jdbc, json, provider, storage, cipher, settlement, tx, workerConcurrency, 0, 0, 0);
  }

  GenerationTaskConsumer(StreamPublisher streams, ConsumerLease leases, DurableInbox inbox,
      JdbcTemplate jdbc, ObjectMapper json, ImageProvider provider, ObjectStorage storage,
      CredentialCipher cipher, GenerationSettlementService settlement, TransactionTemplate tx,
      int workerConcurrency, int perUserConcurrency, int perNodeConcurrency, int platformConcurrency) {
    this.streams = streams; this.leases = leases; this.inbox = inbox; this.jdbc = jdbc;
    this.concurrencyGate = new GenerationConcurrencyGate(jdbc, perUserConcurrency, perNodeConcurrency, platformConcurrency);
    this.json = json; this.provider = provider; this.storage = storage;
    this.cipher = cipher; this.settlement = settlement; this.tx = tx;
    int threads = Math.max(1, Math.min(workerConcurrency, 16));
    this.workerSlots = new Semaphore(threads);
    this.taskWorkers = Executors.newFixedThreadPool(threads, runnable -> {
      Thread thread = new Thread(runnable, "generation-task-worker");
      thread.setDaemon(true);
      return thread;
    });
  }

  @Scheduled(fixedDelayString = "${dream-space.queue.consumer-delay-ms:500}")
  public void poll() {
    jobs.run("generation-consumer", this::pollInternal);
  }

  @Autowired(required = false)
  void setOperationsJobRunRecorder(OperationsJobRunRecorder recorder) { this.jobs = recorder; }

  private void pollInternal() {
    var lease = leases.acquire(CONSUMER);
    if (!lease.acquired()) return;
    try {
      recoverStaleClaims();
      streams.ensureConsumerGroup();
      // Pending records are retried first, but they must not monopolize the
      // read cycle while local workers are already processing them. Once every
      // available slot has been filled from pending, the next poll will retry
      // the remainder; otherwise fill the remaining slots with fresh messages.
      // This keeps a slow task from holding all later tasks in "waiting".
      String pendingOffset = "0";
      while (workerSlots.availablePermits() > 0) {
        var pending = streams.readPending(CONSUMER, pendingOffset);
        if (pending == null || pending.isEmpty()) break;
        submitRecords(pending);
        pendingOffset = pending.get(pending.size() - 1).getId().toString();
        if (pending.size() < streams.batchSize()) break;
      }
      if (workerSlots.availablePermits() > 0) submitRecords(streams.read(CONSUMER));
    } finally { leases.release(lease); }
  }

  private void submitRecords(List<MapRecord<String, Object, Object>> records) {
    if (records == null || records.isEmpty()) return;
    for (var record : records) {
      // readPending() returns records that may still be running locally. Check
      // the fence before taking a slot so those records do not reduce capacity.
      String recordKey = record.getId().toString();
      if (inFlightRecords.contains(recordKey)) continue;
      if (!workerSlots.tryAcquire()) break;
      if (!inFlightRecords.add(recordKey)) {
        workerSlots.release();
        continue;
      }
      try {
        taskWorkers.submit(() -> {
          try {
            process(record);
          } catch (RuntimeException failure) {
            // Keep the pending record for recovery. Never log provider bodies or credentials.
            log.warn("Generation event {} not committed ({}): {}", record.getId(),
                failure.getClass().getSimpleName(), safeFailureMessage(failure), failure);
          } finally {
            inFlightRecords.remove(recordKey);
            workerSlots.release();
          }
        });
      } catch (RuntimeException rejected) {
        inFlightRecords.remove(recordKey);
        workerSlots.release();
        throw rejected;
      }
    }
  }

  @PreDestroy
  void shutdownWorkers() {
    taskWorkers.shutdown();
    try {
      if (!taskWorkers.awaitTermination(5, TimeUnit.SECONDS)) taskWorkers.shutdownNow();
    } catch (InterruptedException interrupted) {
      taskWorkers.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  /** Fences claims left behind by a crashed worker so reserved credits cannot remain frozen forever. */
  void recoverStaleClaims() {
    tx.executeWithoutResult(ignored -> {
      var stale = jdbc.queryForList("""
          select id,image_count from generation_tasks
          where status='running' and (claim_token is null or claimed_at is null
              or claimed_at < now() - interval '15 minutes')
          for update skip locked
          """);
      for (var row : stale) {
        Object rawId = row.get("id");
        Object rawImageCount = row.get("image_count");
        // Defensive guard for a partially upgraded schema or an unexpected
        // driver row. Leave the claim for the next poll rather than making the
        // scheduler fail and masking other queue work.
        if (!(rawId instanceof UUID id) || !(rawImageCount instanceof Number count)) {
          log.warn("Skipping malformed stale generation claim row: keys={}", row.keySet());
          continue;
        }
        int expectedImages = count.intValue();
        List<StoredAsset> recovered = storedResult(id, expectedImages);
        if (recovered != null) {
          // Rebuild durable asset metadata idempotently after a committed object-store write.
          for (StoredAsset asset : recovered) insertAsset(id, asset);
          jdbc.update("update generation_tasks set status='reviewing',claim_token=null,claimed_at=null,updated_at=now() where id=? and status='running'", id);
          new GenerationReviewPolicy(jdbc, settlement).apply(id);
          log.warn("Recovered stored generation result for stale task {}", id);
          continue;
        }
        // An absent attempt is a valid pre-upstream state: the worker may have
        // crashed after claiming the task but before sending anything upstream.
        // queryForObject throws for an empty result, which would roll back the
        // recovery transaction and leave the reservation stuck forever. Keep
        // real database errors exceptional, but represent an empty result as
        // null so the safe release path below can run.
        var attemptRows = jdbc.queryForList(
            "select lifecycle_state from task_attempts where task_id=? order by attempt_no desc limit 1",
            id);
        Object lifecycleValue = attemptRows.isEmpty() ? null : attemptRows.getFirst().get("lifecycle_state");
        String lifecycle = lifecycleValue == null ? null : String.valueOf(lifecycleValue);
        if (lifecycle != null && !"failed".equals(lifecycle)) {
          // A started/unknown/received result means an upstream side effect may
          // already exist. Never release the reservation and blindly call a
          // second node. Put the task in an explicit reconciliation state.
          jdbc.update("update generation_tasks set status='reconciliation_required',failure_reason=coalesce(failure_reason,?),claim_token=null,claimed_at=null,updated_at=now() where id=? and status='running'",
              "上游请求或结果落库状态未知，需要核对后再结算", id);
          GenerationReconciliationService.schedule(jdbc, id, false);
          log.error("Generation task {} requires reconciliation after stale attempt state {}", id, lifecycle);
          continue;
        }
        // With no attempt or an explicitly failed attempt, the provider did not
        // leave a result that can be recovered, so the original release path is safe.
        settlement.fail(id);
        jdbc.update("update generation_tasks set failure_reason=coalesce(failure_reason,'任务处理超时：图片服务调用或 Worker 事务未在规定时间内完成'),claim_token=null,claimed_at=null,updated_at=now() where id=? and status='failed'", id);
      }
    });
  }

  private record StoredAsset(int index, String objectKey, String contentType, Integer width, Integer height, Long byteSize) {}

  private List<StoredAsset> storedResult(UUID taskId, int expectedImages) {
    if (expectedImages < 1 || expectedImages > 8) return null;
    List<StoredAsset> assets = new ArrayList<>();
    try {
      for (int index = 0; index < expectedImages; index++) {
        var known = jdbc.queryForList("select object_key,content_type,pixel_width,pixel_height,byte_size from generation_assets where task_id=? and asset_index=?", taskId,index);
        String key = known.isEmpty() ? null : String.valueOf(known.getFirst().get("object_key"));
        if (key == null || !storage.exists(key)) {
          key = null;
          for (String extension : List.of("png","jpg","webp")) {
            String candidate = "generation/"+taskId+"/"+index+"."+extension;
            if (storage.exists(candidate)) { key = candidate; break; }
          }
        }
        if (key == null) return null;
        byte[] bytes;
        try (var stream = storage.get(key)) { bytes = stream.readNBytes(com.dreamspace.shared.images.GptImage2Parameters.MAX_REFERENCE_BYTES + 1); }
        var metadata = com.dreamspace.shared.images.ImagePayloadValidator.validate(bytes);
        assets.add(new StoredAsset(index,key,metadata.contentType(),metadata.width(),metadata.height(),metadata.byteSize()));
      }
      return assets;
    } catch (Exception failure) {
      log.warn("Stored generation result could not be validated for task {} ({})", taskId,failure.getClass().getSimpleName());
      return null;
    }
  }

  private void insertAsset(UUID taskId, StoredAsset asset) {
    jdbc.update("""
        insert into generation_assets(task_id,asset_index,object_key,content_type,pixel_width,pixel_height,byte_size)
        values(?,?,?,?,?,?,?)
        on conflict(task_id,asset_index) do update set
          content_type=coalesce(generation_assets.content_type,excluded.content_type),
          pixel_width=coalesce(generation_assets.pixel_width,excluded.pixel_width),
          pixel_height=coalesce(generation_assets.pixel_height,excluded.pixel_height),
          byte_size=coalesce(generation_assets.byte_size,excluded.byte_size)
        """,taskId,asset.index(),asset.objectKey(),asset.contentType(),asset.width(),asset.height(),asset.byteSize());
  }

  void process(MapRecord<String, Object, Object> record) {
    var values = record.getValue();
    UUID event = UUID.fromString(String.valueOf(values.get("event_id")));
    Boolean accepted = tx.execute(status -> inbox.begin(CONSUMER, event));
    if (!Boolean.TRUE.equals(accepted)) { streams.ack(record.getId()); return; }
    try {
      if ("generation.task.queued".equals(String.valueOf(values.get("event_type")))) {
        UUID task;
        try { task = UUID.fromString(json.readTree(String.valueOf(values.get("payload"))).path("taskId").asText()); }
        catch (Exception malformed) {
          tx.executeWithoutResult(ignored -> { throw new IllegalArgumentException("Invalid generation task event"); });
          throw new IllegalArgumentException("Invalid generation task event");
        }
        if (!execute(task)) return;
      }
      tx.executeWithoutResult(ignored -> inbox.complete(CONSUMER, event));
    } catch (RuntimeException failure) {
      // Leave inbox event incomplete so Redis redelivery can recover it.
      throw failure;
    }
    // Redis must never acknowledge a transaction that can still roll back.
    streams.ack(record.getId());
  }

  private record ClaimDecision(Map<String, Object> task, int firstAttemptNo, boolean deferred, int startEndpointIndex) {}

  private boolean execute(UUID taskId) {
    var endpoints = jdbc.queryForList("""
        select e.id endpoint_id,e.model_id,e.role,e.protocol,e.base_url,e.timeout_ms,
               m.provider_model_id,p.code provider_code,c.encrypted_secret,
               (c.status='active' and c.encrypted_secret is not null and c.encrypted_secret<>'') configured,
               coalesce((m.capabilities->>'referenceImage')::boolean,false) reference_image
        from model_endpoints e join models m on m.id=e.model_id
        join model_providers p on p.id=m.provider_id
        left join provider_credentials c on c.id=e.credential_id and c.status='active' and c.provider_id=m.provider_id
        where e.enabled=true and p.status='active' and m.status='active'
        order by case when e.role='primary' then 0 else 1 end,e.id
        """);
    // GPT Image 2 is an explicit route contract. Never route the same immutable
    // request to a different model/protocol or silently drop unsupported fields.
    boolean validEndpoints = !endpoints.isEmpty()
        && endpoints.stream().map(e -> e.get("model_id")).distinct().count() == 1
        && endpoints.stream().anyMatch(e -> "primary".equals(e.get("role")))
        && endpoints.stream().allMatch(e -> "openai_images".equalsIgnoreCase(String.valueOf(e.get("protocol")))
            && "gpt-image-2".equals(String.valueOf(e.get("provider_model_id")))
            && Boolean.TRUE.equals(e.get("configured")));
    UUID claim = UUID.randomUUID();
    ClaimDecision decision = tx.execute(status -> {
      Map<String, Object> row = jdbc.queryForMap("""
          select prompt,aspect_ratio,resolution,image_count,user_id,status,claim_token,idempotency_key,
                 pending_failover_endpoint_id,image_parameters::text image_parameters,reference_object_key
          from generation_tasks where id=? for update
          """, taskId);
      if (!"queued".equals(row.get("status"))) {
        return new ClaimDecision(row, 0, "running".equals(row.get("status")), 0);
      }
      int startEndpointIndex = 0;
      Object pendingEndpoint = row.get("pending_failover_endpoint_id");
      if (pendingEndpoint != null) {
        startEndpointIndex = -1;
        for (int index = 0; index < endpoints.size(); index++) {
          if (pendingEndpoint.toString().equals(endpoints.get(index).get("endpoint_id").toString())) {
            startEndpointIndex = index;
            break;
          }
        }
        // If an operator removed or disabled the pending fallback, resume from
        // the currently configured primary path instead of leaving the task
        // queued forever on an endpoint that no longer exists.
        if (startEndpointIndex < 0) startEndpointIndex = 0;
      }
      boolean hasReference = row.get("reference_object_key") != null;
      boolean referenceSupported = endpoints.stream().allMatch(e -> Boolean.TRUE.equals(e.get("reference_image")));
      boolean routeCanServeTask = validEndpoints && (!hasReference || referenceSupported);
      Object admissionEndpoint = routeCanServeTask ? endpoints.get(startEndpointIndex).get("endpoint_id") : null;
      if (!concurrencyGate.tryAdmitTask(row.get("user_id"), admissionEndpoint)) {
        return new ClaimDecision(row, 0, true, 0);
      }
      int updated = jdbc.update("update generation_tasks set status='running',claim_token=?,claimed_at=now(),pending_failover_endpoint_id=null,updated_at=now() where id=? and status='queued'", claim, taskId);
      if (updated != 1) return new ClaimDecision(row, 0, true, 0);
      if (!routeCanServeTask) return new ClaimDecision(row, -1, false, 0);
      int attemptNo = jdbc.queryForObject("select coalesce(max(attempt_no),0)+1 from task_attempts where task_id=?",
          Integer.class, taskId);
      // The node admission check and started attempt are in the same transaction,
      // so another worker cannot pass the limit between checking and claiming.
      insertAttemptStarted(taskId, attemptNo, endpoints.get(startEndpointIndex), row);
      return new ClaimDecision(row, attemptNo, false, startEndpointIndex);
    });
    if (decision == null || decision.deferred()) return false;
    Map<String, Object> task = decision.task();
    if (decision.firstAttemptNo() == 0) return true; // terminal duplicate event
    if (decision.firstAttemptNo() < 0) {
      String reason = validEndpoints ? "当前生成节点不支持此任务的参考图编辑能力" : "没有可用的 GPT Image 2 主备节点或节点凭据未配置";
      failClaimed(taskId, claim, reason);
      return true;
    }
    int attempt = decision.firstAttemptNo() - 1;
    ImageProvider.Result result = null;
    boolean resultStateUnknown = false;
    for (int endpointIndex = decision.startEndpointIndex(); endpointIndex < endpoints.size(); endpointIndex++) {
      var endpoint = endpoints.get(endpointIndex);
      int attemptNo = ++attempt;
      long started = System.nanoTime();
      if (endpointIndex > decision.startEndpointIndex()) {
        if (!tryStartEndpointAttempt(taskId, claim, endpoint, attemptNo, task)) {
          parkForEndpointCapacity(taskId, claim, endpoint);
          return false;
        }
      }

      Exception failure = null;
      try {
        var configuration = new ImageProvider.Endpoint(endpoint.get("endpoint_id").toString(),
            (String) endpoint.get("role"), (String) endpoint.get("provider_code"), (String) endpoint.get("protocol"),
            (String) endpoint.get("base_url"), cipher.decrypt((String) endpoint.get("encrypted_secret")),
            (String) endpoint.get("provider_model_id"), ((Number) endpoint.get("timeout_ms")).intValue());
        var parameters = imageParameters(task);
        var referenceImage = loadReferenceImage(taskId, task);
        result = provider.generate(configuration, new ImageProvider.Request((String) task.get("prompt"),
            (String) task.get("aspect_ratio"), parameters.resolution(),
            ((Number) task.get("image_count")).intValue(), (String) task.get("idempotency_key"),
            parameters.size(), parameters.quality(), parameters.outputFormat(), parameters.outputCompression(),
            parameters.background(), referenceImage));
        if (result == null || result.images() == null || result.images().isEmpty()
            || result.images().size() > ((Number) task.get("image_count")).intValue()) {
          throw new IllegalStateException("Invalid image result count");
        }
      } catch (Exception error) { failure = error; result = null; }

      Integer status = failure instanceof HttpImageProvider.ProviderException http ? Integer.valueOf(http.status)
          : failure instanceof HttpImageProvider.ResultRetrievalException retrieval && retrieval.httpStatus() != null
              ? retrieval.httpStatus()
          : result == null ? null : Integer.valueOf(result.httpStatus());
      String lifecycle = failure == null ? "response_received"
          : failure instanceof HttpImageProvider.ResultRetrievalException ? "response_received"
          : failure instanceof IOException || failure instanceof InterruptedException ? "unknown" : "failed";
      if (failure instanceof HttpImageProvider.ResultRetrievalException) resultStateUnknown = true;
      try {
        updateAttemptOutcome(taskId, attemptNo, status,
            failure == null && result != null && result.retrievalDiagnostic() != null ? "PartialResult"
                : failure == null ? null : failure.getClass().getSimpleName(),
            failure == null && result != null ? result.retrievalDiagnostic() : failure == null ? null : safeFailureMessage(failure),
            (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000),
            failoverReason(failure, endpointIndex < endpoints.size() - 1),
            failure instanceof HttpImageProvider.ProviderException providerFailure ? providerFailure.requestId()
                : failure == null && result != null ? result.upstreamRequestId() : null,
            failure == null && result != null ? result.upstreamImageCount() : null,
            lifecycle, failure == null || failure instanceof HttpImageProvider.ResultRetrievalException);
      } catch (DataAccessException persistenceFailure) {
        // The provider call already happened. If its attempt outcome cannot be
        // recorded, releasing credits or calling another node would make the
        // upstream side effect unknowable and can create duplicate images.
        log.error("Generation task {} attempt outcome persistence failed: {}", taskId,
            safeFailureMessage(persistenceFailure), persistenceFailure);
        markReconciliationRequired(taskId, claim, "调用结果记录失败，需要核对上游请求：" + safeFailureMessage(persistenceFailure));
        return true;
      }
      if (failure == null) break;
      if (failure instanceof HttpImageProvider.ResultRetrievalException retrieval
          && "invalid_html".equals(retrieval.diagnostic())) {
        markReconciliationRequired(taskId, claim, "上游返回网页，未收到图片，请检查图像接口地址和网关", true);
        return true;
      }
      if (failure instanceof InterruptedException) {
        Thread.currentThread().interrupt();
        markReconciliationRequired(taskId, claim, "Worker 中断，调用结果状态未知，需要核对上游请求");
        throw new IllegalStateException("Worker interrupted");
      }
      if (failure instanceof IOException) {
        // HttpClient may throw after the request reached the gateway but before
        // its response was received. Do not send the same task to another node
        // or release its reservation while the upstream side effect is unknown.
        markReconciliationRequired(taskId, claim, "上游请求发生网络异常且响应未确认，需要核对上游请求后再处理");
        return true;
      }
      if (!canFailOver(failure)) break;
    }
    if (result == null) {
      if (resultStateUnknown) {
        markReconciliationRequired(taskId, claim, "上游已返回成功但结果取回或解析失败，需要核对上游请求");
      } else {
        failClaimed(taskId, claim, "图片服务调用失败");
      }
      return true;
    }
    final ImageProvider.Result completedResult = result;
    try {
      if (!markAttemptPersisting(taskId, claim)) return true;
      // Store all files before creating review rows; storage failure cannot leave half a review task.
      for (int index = 0; index < completedResult.images().size(); index++) {
        var image = completedResult.images().get(index);
        storage.put(assetKey(taskId, index, image.contentType()), new ByteArrayInputStream(image.bytes()), image.bytes().length, image.contentType());
      }
    } catch (RuntimeException storageFailure) {
      // A result was received, so do not fail over or release the reservation.
      // Stale recovery will either rebuild assets from complete objects or mark
      // the task for reconciliation when storage is incomplete.
      String reason = "结果已收到，但对象存储写入失败：" + safeFailureMessage(storageFailure);
      markAttemptPersistenceFailure(taskId, reason);
      // Do not leave the task in running until stale-claim recovery. The
      // upstream side effect is already real, so release is unsafe; surface an
      // explicit reconciliation state immediately and retain the reservation.
      markReconciliationRequired(taskId, claim, reason);
      log.error("Generation task {} result storage incomplete: {}", taskId,
          safeFailureMessage(storageFailure), storageFailure);
      return true;
    }
    tx.executeWithoutResult(ignored -> {
      var owned = jdbc.queryForList("select id from generation_tasks where id=? and claim_token=? and status='running' for update", taskId, claim);
      if (owned.isEmpty()) return;
      for (int index = 0; index < completedResult.images().size(); index++) {
        var image = completedResult.images().get(index);
        insertAsset(taskId,new StoredAsset(index,assetKey(taskId,index,image.contentType()),image.contentType(),
            image.width()>0?image.width():null,image.height()>0?image.height():null,(long)image.bytes().length));
      }
      jdbc.update("update task_attempts set lifecycle_state='assets_persisted',persistence_error=null where task_id=? and attempt_no=(select max(attempt_no) from task_attempts where task_id=?)",
          taskId, taskId);
      jdbc.update("update generation_tasks set status='reviewing',claim_token=null,claimed_at=null,updated_at=now() where id=? and claim_token=?", taskId, claim);
      new GenerationReviewPolicy(jdbc, settlement).apply(taskId);
    });
    return true;
  }

  private boolean tryStartEndpointAttempt(UUID taskId, UUID claim, Map<String, Object> endpoint,
      int attemptNo, Map<String, Object> task) {
    Boolean started = tx.execute(ignored -> {
      if (!concurrencyGate.tryAdmitEndpoint(endpoint.get("endpoint_id"))) return false;
      insertAttemptStarted(taskId, attemptNo, endpoint, task);
      return true;
    });
    return Boolean.TRUE.equals(started);
  }

  /**
   * Return a task to the durable queue when its fallback node is full. Persisting
   * the endpoint prevents a redelivery from calling the failed primary again.
   */
  private void parkForEndpointCapacity(UUID taskId, UUID claim, Map<String, Object> endpoint) {
    Integer parked = tx.execute(ignored -> jdbc.update("""
        update generation_tasks
        set status='queued',claim_token=null,claimed_at=null,pending_failover_endpoint_id=?,updated_at=now()
        where id=? and claim_token=? and status='running'
        """, endpoint.get("endpoint_id"), taskId, claim));
    if (Integer.valueOf(1).equals(parked)) {
      log.info("Generation task {} returned to queue awaiting fallback endpoint capacity", taskId);
    } else {
      log.warn("Generation task {} could not be parked for fallback capacity because its claim changed", taskId);
    }
  }

  private void markReconciliationRequired(UUID taskId, UUID claim, String reason) {
    markReconciliationRequired(taskId, claim, reason, false);
  }

  private void markReconciliationRequired(UUID taskId, UUID claim, String reason, boolean invalidHtml) {
    tx.executeWithoutResult(ignored -> {
      int changed = jdbc.update("update generation_tasks set status='reconciliation_required',failure_reason=?,claim_token=null,claimed_at=null,updated_at=now() where id=? and claim_token=? and status='running'",
          reason, taskId, claim);
      if (changed == 1) {
        GenerationReconciliationService.schedule(jdbc, taskId, invalidHtml);
        log.warn("Generation task {} scheduled for reconciliation", taskId);
      }
    });
  }

  private void insertAttemptStarted(UUID taskId, int attemptNo, Map<String, Object> endpoint, Map<String, Object> task) {
    jdbc.update("""
        insert into task_attempts(task_id,attempt_no,node_role,provider_code,provider_model_id,
            request_snapshot,response_status,error_type,error_message,duration_ms,failover_reason,model_endpoint_id,upstream_request_id,upstream_image_count,
            lifecycle_state,request_started_at)
        values(?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,'started',now())
        """, taskId, attemptNo, endpoint.get("role"), endpoint.get("provider_code"), endpoint.get("provider_model_id"),
        requestSnapshot(task), null, null, null, 0, null, endpoint.get("endpoint_id"), null, null);
  }

  private void updateAttemptOutcome(UUID taskId, int attemptNo, Integer responseStatus, String errorType,
      String errorMessage, int durationMs, String failoverReason, String upstreamRequestId,
      Integer upstreamImageCount, String lifecycle, boolean responseReceived) {
    jdbc.update("""
        update task_attempts set response_status=?,error_type=?,error_message=?,duration_ms=?,failover_reason=?,
            upstream_request_id=?,upstream_image_count=?,lifecycle_state=?,
            response_received_at=case when ? then now() else response_received_at end
        where task_id=? and attempt_no=?
        """, responseStatus, errorType, errorMessage, durationMs, failoverReason, upstreamRequestId,
        upstreamImageCount, lifecycle, responseReceived, taskId, attemptNo);
  }

  private boolean markAttemptPersisting(UUID taskId, UUID claim) {
    // A delayed response must never publish a result for a task already fenced or settled.
    return jdbc.update("""
        update task_attempts set lifecycle_state='assets_persisting',persistence_error=null
        where task_id=? and attempt_no=(select max(attempt_no) from task_attempts where task_id=?)
          and exists(select 1 from generation_tasks where id=? and status='running' and claim_token=?)
        """, taskId, taskId, taskId, claim) == 1;
  }

  private void markAttemptPersistenceFailure(UUID taskId, String error) {
    try {
      jdbc.update("update task_attempts set lifecycle_state='assets_persisting',persistence_error=? where task_id=? and attempt_no=(select max(attempt_no) from task_attempts where task_id=?)",
          error, taskId, taskId);
    } catch (RuntimeException updateFailure) {
      log.error("Generation task {} persistence failure could not be recorded: {}", taskId,
          safeFailureMessage(updateFailure), updateFailure);
    }
  }

  private void failClaimed(UUID taskId, UUID claim, String fallbackReason) {
    tx.executeWithoutResult(ignored -> {
      // Lock and validate ownership without clearing the claim: V5 forbids a
      // running task with a null claim_token, even inside a transaction.
      var owned = jdbc.queryForList("select id from generation_tasks where id=? and claim_token=? and status='running' for update",
          taskId, claim);
      if (owned.isEmpty()) return;
      settlement.fail(taskId);
      // Preserve a safe, human-readable reason on the task so the admin detail
      // view can explain terminal failures without exposing credentials.
      String reason = jdbc.queryForObject("""
          select coalesce(string_agg(concat(node_role, '节点 ', coalesce('HTTP ' || response_status, error_type),
              case when error_message is null or error_message = '' then '' else ': ' || error_message end), '； ' order by attempt_no), ?)
          from task_attempts where task_id=? and error_type is not null
          """, String.class, fallbackReason, taskId);
      jdbc.update("update generation_tasks set claim_token=null,claimed_at=null where id=? and claim_token=? and status='failed'",
          taskId, claim);
      jdbc.update("update generation_tasks set failure_reason=? where id=? and status='failed'",
          reason, taskId);

    });
  }

  private static String safeFailureMessage(Throwable failure) {
    if (failure instanceof HttpImageProvider.ResultRetrievalException retrieval) {
      String diagnostic = retrieval.diagnostic();
      String result = "结果取回失败（" + diagnostic + "）";
      return result.substring(0, Math.min(300, result.length()));
    }
    String message = failure.getMessage();
    if (message == null || message.isBlank()) return failure.getClass().getSimpleName();
    // Never persist provider credentials or an unbounded response body.
    message = message.replaceAll("(?i)(api[-_ ]?key|authorization|token|secret)\\s*[:=]\\s*[^,; ]+", "$1=[redacted]");
    return message.length() > 300 ? message.substring(0, 300) + "…" : message;
  }

  static boolean canFailOver(Exception failure) {
    if (failure instanceof HttpImageProvider.ProviderException http) {
      // A provider response is an explicit upstream failure regardless of its
      // status code. Record it, then give the configured backup the same request.
      return true;
    }
    // An IOException (including an HTTP timeout) may occur after the gateway
    // accepted the request. It is an unknown outcome, not a safe failover signal.
    // A node-local credential/configuration failure must not prevent a healthy
    // backup node from serving the task. Other internal processing errors stay
    // terminal so we do not duplicate a request that was never sent upstream.
    if (failure instanceof IllegalStateException) {
      String message = failure.getMessage();
      return message != null && (message.startsWith("Credential decryption failed")
          || message.startsWith("模型节点未配置 API Key")
          || message.startsWith("图片协议适配尚未完成"));
    }
    return false;
  }

  private static String extractRequestId(String message) {
    if (message == null) return null;
    var matcher = java.util.regex.Pattern.compile("(?:^|;)request_id=([^; ]+)").matcher(message);
    return matcher.find() ? matcher.group(1) : null;
  }

  private static String failoverReason(Exception failure, boolean backupAvailable) {
    if (failure == null) return "本次调用成功，无需切备";
    if (failure instanceof HttpImageProvider.ResultRetrievalException retrieval)
      return "invalid_html".equals(retrieval.diagnostic()) ? "上游返回网页，核对后释放，不自动切备" : "取回结果异常，进入核对，不自动切备";
    if (failure instanceof IOException) return "网络异常导致调用结果未知，进入核对，不自动切备";
    if (!canFailOver(failure)) return "内部处理错误，不自动切备";
    return backupAvailable ? "符合自动切备条件，已尝试后续备用节点" : "符合自动切备条件，但没有可用的后续备用节点";
  }

  private static String assetKey(UUID taskId, int index) { return assetKey(taskId,index,"image/png"); }
  private static String assetKey(UUID taskId, int index, String contentType) {
    String extension = switch(contentType) { case "image/jpeg"->"jpg"; case "image/webp"->"webp"; default->"png"; };
    return "generation/" + taskId + "/" + index + "." + extension;
  }

  private com.dreamspace.shared.images.GptImage2Parameters.Parameters imageParameters(Map<String,Object> task) {
    String ratio=(String)task.get("aspect_ratio"), resolution=(String)task.get("resolution");
    Object raw=task.get("image_parameters");
    if (raw==null) return com.dreamspace.shared.images.GptImage2Parameters.normalize(ratio,resolution,null,null,null,null);
    try {
      var node=json.readTree(String.valueOf(raw));
      return com.dreamspace.shared.images.GptImage2Parameters.normalize(ratio,resolution,
          node.path("quality").asText("auto"),node.path("outputFormat").asText("png"),
          node.path("outputCompression").isInt()?node.path("outputCompression").intValue():null,
          node.path("background").asText("opaque"));
    } catch (Exception invalid) { throw new IllegalStateException("Task image parameter snapshot is invalid"); }
  }

  private ImageProvider.ReferenceImage loadReferenceImage(UUID taskId,Map<String,Object> task) throws IOException {
    Object referenceKey=task.get("reference_object_key");
    if(referenceKey==null)return null;
    var rows=jdbc.queryForList("""
        select r.object_key,r.content_type,r.sha256
        from generation_reference_uploads r join generation_tasks t on t.id=? and t.user_id=r.user_id
        where r.reference_key=? and r.deleted_at is null
        """,taskId,referenceKey);
    if(rows.isEmpty())throw new IllegalStateException("Task reference image is unavailable");
    var row=rows.getFirst();
    byte[] bytes;
    try(var input=storage.get(String.valueOf(row.get("object_key")))) {
      bytes=input.readNBytes(com.dreamspace.shared.images.GptImage2Parameters.MAX_REFERENCE_BYTES+1);
    }
    var metadata=com.dreamspace.shared.images.ImagePayloadValidator.validate(bytes);
    if(!metadata.contentType().equals(String.valueOf(row.get("content_type")))
        ||!sha256(bytes).equals(String.valueOf(row.get("sha256"))))
      throw new IllegalStateException("Task reference image validation failed");
    return new ImageProvider.ReferenceImage(bytes,metadata.contentType());
  }
  private static String sha256(byte[] bytes) {
    try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
    catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  private String requestSnapshot(Map<String, Object> task) {
    try {
      var snapshot=new java.util.LinkedHashMap<String,Object>();
      snapshot.put("prompt",task.get("prompt")); snapshot.put("aspectRatio",task.get("aspect_ratio"));
      snapshot.put("resolution",task.get("resolution")); snapshot.put("count",task.get("image_count"));
      snapshot.put("imageParameters",task.get("image_parameters"));
      snapshot.put("hasReferenceImage",task.get("reference_object_key")!=null);
      return json.writeValueAsString(snapshot);
    } catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid request snapshot"); }
  }
}
