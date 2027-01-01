package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.credits.GenerationReviewPolicy;
import com.dreamspace.shared.images.GptImage2Parameters;
import com.dreamspace.shared.images.ImageProfile;
import com.dreamspace.shared.images.ImageDownloadStatus;
import com.dreamspace.shared.images.DraftPricing;
import com.dreamspace.shared.images.ImageAdapter;
import com.dreamspace.shared.images.ImagePayloadValidator;
import com.dreamspace.shared.images.ModelDraft;
import com.dreamspace.shared.images.ReferencePolicy;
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
  private final OrderedImageUnits units;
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
    this.units = new OrderedImageUnits(jdbc,tx,storage,settlement);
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
          select id,image_count,per_image from generation_tasks
          where media_type='image' and status='running' and (claim_token is null or claimed_at is null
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
        if (Boolean.TRUE.equals(row.get("per_image"))) {
          units.stale(id);
          continue;
        }
        int expectedImages = count.intValue();
        List<StoredAsset> recovered = storedResult(id, expectedImages);
        if (recovered != null) {
          // Rebuild durable asset metadata idempotently after a committed object-store write.
          for (StoredAsset asset : recovered) insertAsset(id, asset);
          jdbc.update("update generation_tasks set status='reviewing',claim_token=null,claimed_at=null,updated_at=now() where id=? and status='running'", id);
          ImageResultReceipt.clear(jdbc,id);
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

  private record ClaimDecision(Map<String, Object> task, List<Map<String,Object>> endpoints,
                               int firstAttemptNo, boolean deferred, int startEndpointIndex) {}

  private List<Map<String,Object>> endpoints(Map<String,Object> task) {
    if (task.get("image_publication_id")!=null) return jdbc.queryForList("""
        select n.endpoint_id,a.model_id,n.role,n.protocol,n.base_url,n.timeout_ms,n.credential_id,
               v.provider_model_id,v.provider_code,v.reference_image,v.adapter,
               draft.preset_code,draft.preset_version,v.custom_template,
               p.binding->>'template' as pinned_template,p.binding->'models'->>'image' as pinned_model,
               (d.configuration->'fields')::text option_fields,
               v.draft_version,array_to_json(d.dimensions)::text price_axes,
               d.configuration->'modes' @> '[{"id":"text"}]'::jsonb text_allowed,
               (select choice::text from jsonb_array_elements(d.configuration->'modes') choice
                  where choice->>'id'='reference') reference_mode,
               (k.status='active' and k.encrypted_secret<>'') configured
        from image_publication_nodes n
        join image_publication_versions v on (v.publication_id,v.version)=(n.publication_id,n.version)
        join image_publications a on a.id=v.publication_id
        left join model_draft_versions d on (d.draft_id,d.version)=(v.draft_id,v.draft_version)
        left join model_drafts draft on draft.id=d.draft_id and draft.id=a.draft_id
        left join model_presets p on (p.code,p.version)=(draft.preset_code,draft.preset_version) and p.media='image'
        join provider_credentials k on k.id=n.credential_id
        where (n.publication_id,n.version)=(?,?)
        order by case when n.role='primary' then 0 else 1 end,n.endpoint_id
        """,task.get("image_publication_id"),task.get("image_publication_version"));
    // V60 requires all pre-upgrade tasks to be drained. If a legacy task still
    // reaches this branch, it can only use the original GPT binding.
    return jdbc.queryForList("""
        select n.endpoint_id,a.model_id,n.role,n.protocol,n.base_url,n.timeout_ms,n.credential_id,
               v.provider_model_id,v.provider_code,c.encrypted_secret,
               (c.status='active' and c.encrypted_secret is not null and c.encrypted_secret<>'') configured,
               v.reference_image
        from image_catalog d join image_publications a on a.id=d.legacy_id and a.enabled
        join image_publication_versions v on v.publication_id=a.id and v.version=a.current_version
        join image_publication_nodes n on n.publication_id=a.id and n.version=a.current_version
        join model_providers p on p.code=v.provider_code and p.status='active'
        left join provider_credentials c on c.id=n.credential_id and c.status='active' and c.provider_id=p.id
        where d.singleton and v.adapter='gpt_image_2'
        order by case when n.role='primary' then 0 else 1 end,n.endpoint_id
        """);
  }

  private static int referenceCount(Map<String,Object> task) {
    if (task.get("reference_count") instanceof Number count) return count.intValue();
    return task.get("reference_object_key")==null?0:1;
  }

  private static boolean usable(Map<String,Object> node,Map<String,Object> task) {
    if (!Boolean.TRUE.equals(node.get("configured")) ||
        referenceCount(task)>0 && !Boolean.TRUE.equals(node.get("reference_image"))) return false;
    var adapter=(String)node.get("adapter");
    if (adapter==null || ImageAdapter.LEGACY.equals(adapter))
      return "openai_images".equals(node.get("protocol")) && "gpt-image-2".equals(node.get("provider_model_id"));
    if (!(node.get("preset_version") instanceof Number version)) return false;
    var template=(String)node.get("custom_template");
    if (!java.util.Objects.equals(template,node.get("pinned_template"))) return false;
    var cap=template==null?ImageAdapter.preset((String)node.get("preset_code"),version.intValue())
        :ImageAdapter.bound(template,(String)node.get("pinned_model"));
    return cap!=null && cap.adapter().equals(adapter) && cap.protocol().equals(node.get("protocol"))
        && cap.model().equals(node.get("provider_model_id"))
        && (referenceCount(task)>0 || Boolean.TRUE.equals(node.get("text_allowed")));
  }

  private boolean execute(UUID taskId) {
    UUID claim = UUID.randomUUID();
    ClaimDecision decision = tx.execute(status -> {
      Map<String, Object> row = jdbc.queryForMap("""
          select prompt,aspect_ratio,resolution,image_count,user_id,status,claim_token,idempotency_key,per_image,
                 pending_failover_endpoint_id,image_parameters::text image_parameters,reference_object_key,reference_count,
                 image_publication_id,image_publication_version,image_pricing_snapshot::text image_price
          from generation_tasks where id=? and media_type='image' for update
          """, taskId);
      if (!"queued".equals(row.get("status"))) {
        return new ClaimDecision(row,List.of(),0,"running".equals(row.get("status")),0);
      }
      List<Map<String,Object>> endpoints=endpoints(row);
      boolean validRoute=!endpoints.isEmpty() && "primary".equals(endpoints.getFirst().get("role"))
          && endpoints.stream().map(e->e.get("model_id")).distinct().count()==1;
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
        // A pending failover may never return to the failed primary, even if
        // operators have revoked the only remaining node.
        if (startEndpointIndex>=0 && !"backup".equals(endpoints.get(startEndpointIndex).get("role"))) startEndpointIndex=-1;
      }
      while (startEndpointIndex>=0 && startEndpointIndex<endpoints.size() && !usable(endpoints.get(startEndpointIndex),row)) startEndpointIndex++;
      boolean routeCanServeTask=validRoute && startEndpointIndex>=0 && startEndpointIndex<endpoints.size();
      Object admissionEndpoint = routeCanServeTask ? endpoints.get(startEndpointIndex).get("endpoint_id") : null;
      if (!concurrencyGate.tryAdmitTask(row.get("user_id"), admissionEndpoint)) {
        return new ClaimDecision(row,endpoints,0,true,0);
      }
      int updated = jdbc.update("update generation_tasks set status='running',claim_token=?,claimed_at=now(),pending_failover_endpoint_id=null,updated_at=now() where id=? and media_type='image' and status='queued'", claim, taskId);
      if (updated != 1) return new ClaimDecision(row,endpoints,0,true,0);
      if (!routeCanServeTask) return new ClaimDecision(row,endpoints,-1,false,0);
      int attemptNo = jdbc.queryForObject("select coalesce(max(attempt_no),0)+1 from task_attempts where task_id=?",
          Integer.class, taskId);
      // The node admission check and started attempt are in the same transaction,
      // so another worker cannot pass the limit between checking and claiming.
      if (Boolean.TRUE.equals(row.get("per_image"))) {
        row=new java.util.HashMap<>(row);
        row.put("unit_index",units.next(taskId,((Number)row.get("image_count")).intValue()));
        row.put("unit_lease",claim);
      }
      insertAttemptStarted(taskId, attemptNo, endpoints.get(startEndpointIndex), row);
      return new ClaimDecision(row,endpoints,attemptNo,false,startEndpointIndex);
    });
    if (decision == null || decision.deferred()) return false;
    Map<String, Object> task = decision.task();
    if (decision.firstAttemptNo() == 0) return true; // terminal duplicate event
    if (decision.firstAttemptNo() < 0) {
      if (Boolean.TRUE.equals(task.get("per_image"))) return units.fail(taskId,claim,false,"受理版本没有可用的同款节点，或其凭据已撤销");
      failClaimed(taskId,claim,"受理版本没有可用的同款节点，或其凭据已撤销");
      return true;
    }
    try (var renewal=new ClaimRenewal(taskId,claim)) {
      return dispatch(taskId,claim,decision,renewal);
    }
  }

  // The claim is fenced at every dispatch and write. A stalled job eventually
  // stops renewing, so the usual 15 minute recovery still handles dead workers.
  private final class ClaimRenewal implements AutoCloseable {
    private final long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(35);
    private volatile boolean lost;
    private final Thread heartbeat;
    ClaimRenewal(UUID task,UUID token) {
      heartbeat=Thread.startVirtualThread(()->{
        try {
          while (active()) {
            TimeUnit.MINUTES.sleep(1);
            if (active() && !concurrencyGate.renewClaim(task,token)) lost=true;
          }
        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
          catch (DataAccessException unavailable) { lost=true; }
      });
    }
    boolean active() { return !lost && System.nanoTime()-deadline<0; }
    public void close() { lost=true; heartbeat.interrupt(); }
  }

  private boolean dispatch(UUID taskId,UUID claim,ClaimDecision decision,ClaimRenewal renewal) {
    var task=decision.task();
    int attempt = decision.firstAttemptNo() - 1;
    ImageProvider.Result result = null;
    boolean resultStateUnknown = false;
    Integer unit=(Integer)task.get("unit_index");
    int requested=unit==null?((Number)task.get("image_count")).intValue():1;
    boolean explicitRejection=false;
    String rejectionDetail=null;
    var endpoints=decision.endpoints();
    for (int endpointIndex = decision.startEndpointIndex(); endpointIndex < endpoints.size(); endpointIndex++) {
      var endpoint = endpoints.get(endpointIndex);
      if (!renewal.active()) return true;
      if (!usable(endpoint,task)) continue;
      int attemptNo = ++attempt;
      long started = System.nanoTime();
      if (endpointIndex > decision.startEndpointIndex()) {
        var startedAttempt=tryStartEndpointAttempt(taskId,claim,endpoint,attemptNo,task);
        if (startedAttempt==StartAttempt.LOST) return true;
        if (startedAttempt==StartAttempt.FULL) {
          parkForEndpointCapacity(taskId, claim, endpoint);
          return false;
        }
      }

      Exception failure = null;
      boolean dispatchStarted = false;
      try {
        String adapter=(String)endpoint.get("adapter");
        var parameters=imageParameters(task,endpoint);
        List<ImageProvider.ReferenceImage> references;
        try { references=loadReferences(taskId,task,endpoint); }
        catch (IOException | RuntimeException inaccessible) { throw new IllegalStateException("Task reference image validation failed"); }
        if (!renewal.active()) return true;
        String encrypted=(String)endpoint.get("encrypted_secret");
        if (task.get("image_publication_id")!=null) {
          var ready=credentialAtDispatch(taskId,claim,endpoint.get("credential_id"));
          if (ready.isEmpty()) return true;
          encrypted=(String)ready.getFirst().get("encrypted_secret");
          if (encrypted==null || encrypted.isBlank()) throw new IllegalStateException("模型节点凭据已撤销");
        }
        var configuration = new ImageProvider.Endpoint(endpoint.get("endpoint_id").toString(),
            (String) endpoint.get("role"), (String) endpoint.get("provider_code"), (String) endpoint.get("protocol"),
            (String) endpoint.get("base_url"), cipher.decrypt(encrypted),
            (String) endpoint.get("provider_model_id"), ((Number) endpoint.get("timeout_ms")).intValue(),
            adapter==null?ImageAdapter.LEGACY:adapter,(String)endpoint.get("custom_template"));
        dispatchStarted = true;
        result = provider.generate(configuration, new ImageProvider.Request((String) task.get("prompt"),
            (String) task.get("aspect_ratio"), parameters.resolution(),
            requested, unit==null?(String)task.get("idempotency_key"):taskId+":"+unit,
            parameters.size(), parameters.quality(), parameters.outputFormat(), parameters.outputCompression(),
            parameters.background(),references,referenceCount(task),
            ImageResultReceipt.sink(jdbc,tx,cipher,json,taskId,claim,attemptNo,unit,configuration.adapter(),
                parameters.size(),parameters.outputFormat())));
        if (result == null || result.images() == null || result.images().isEmpty()
            || result.images().size() > requested) {
          throw new HttpImageProvider.ResultRetrievalException("invalid_image_result_count");
        }
      } catch (Exception error) { failure = error; result = null; }

      if (!renewal.active()) return true;
      Integer status = failure instanceof HttpImageProvider.ProviderException http ? Integer.valueOf(http.status)
          : failure instanceof ImageTransportFailure transport ? transport.status
          : failure instanceof HttpImageProvider.ResultRetrievalException retrieval && retrieval.httpStatus() != null
              ? retrieval.httpStatus()
          : result == null ? null : Integer.valueOf(result.httpStatus());
      boolean uncertainUnit = unit != null && dispatchStarted && failure != null
          && !(failure instanceof HttpImageProvider.PublishedRejection);
      String lifecycle = failure == null ? "response_received"
          : failure instanceof HttpImageProvider.ResultRetrievalException ? "response_received"
          : uncertainUnit || failure instanceof IOException || failure instanceof InterruptedException ? "unknown" : "failed";
      if (failure instanceof HttpImageProvider.ResultRetrievalException) resultStateUnknown = true;
      try {
        if (!updateAttemptOutcome(taskId, claim, attemptNo, status,
            failure == null && result != null && result.retrievalDiagnostic() != null ? "PartialResult"
                : failure == null ? null : failure.getClass().getSimpleName(),
            failure == null && result != null ? result.retrievalDiagnostic() : failure == null ? null : safeFailureMessage(failure),
            (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000),
            failoverReason(failure,endpoints.subList(endpointIndex+1,endpoints.size()).stream().anyMatch(e->usable(e,task))),
            failure instanceof HttpImageProvider.ProviderException providerFailure ? providerFailure.requestId()
                : failure instanceof ImageTransportFailure transport ? transport.requestId
                : failure instanceof HttpImageProvider.ResultRetrievalException retrieval ? retrieval.requestId
                : failure == null && result != null ? result.upstreamRequestId() : null,
            failure instanceof HttpImageProvider.ResultRetrievalException retrieval ? retrieval.upstreamCount
                : failure == null && result != null ? Integer.valueOf(result.upstreamImageCount()) : null,
            lifecycle, failure == null || failure instanceof HttpImageProvider.ResultRetrievalException)) return true;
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
      if (failure instanceof HttpImageProvider.ResultRetrievalException link && link.downloadFailure!=null) {
        String code=link.downloadFailure;
        if (unit==null && !link.partial.isEmpty()) {
          if (!markAttemptPersisting(taskId,claim)) return true;
          try {
            for (var part:link.partial.entrySet()) {
              var image=part.getValue();
              storage.put(assetKey(taskId,part.getKey(),image.contentType()),new ByteArrayInputStream(image.bytes()),
                  image.bytes().length,image.contentType());
            }
          } catch (RuntimeException failed) { code="storage"; }
        }
        markReconciliationRequired(taskId,claim,"上游已返回图片链接，"+ImageDownloadStatus.reason(code)
            +(link.saved?"，等待重取":"，未保存可用回执"),false,code);
        return true;
      }
      if (failure instanceof HttpImageProvider.ResultRetrievalException retrieval
          && "invalid_html".equals(retrieval.diagnostic())) {
        markReconciliationRequired(taskId, claim, "上游返回网页，未收到图片，请检查图像接口地址和网关", true);
        return true;
      }
      if (failure instanceof HttpImageProvider.ResultRetrievalException && status != null && status / 100 != 2
          && ImageProfile.isZImageRelay((String)endpoint.get("adapter"), (String)endpoint.get("provider_model_id"))) {
        markReconciliationRequired(taskId, claim, "上游返回 HTTP " + status + "，是否受理未确认，请核对上游请求");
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
        markReconciliationRequired(taskId, claim, failure instanceof ImageTransportFailure transport
            ? transport.description() : "上游请求发生网络异常且响应未确认，需要核对上游请求后再处理");
        return true;
      }
      if (uncertainUnit && !resultStateUnknown) {
        markReconciliationRequired(taskId, claim, "该张请求已发起，结果未确认，请按序号核对");
        return true;
      }
      explicitRejection=failure instanceof HttpImageProvider.PublishedRejection;
      rejectionDetail=failure instanceof HttpImageProvider.PublishedRejection rejected?rejected.detail:null;
      if (!canFailOver(failure)) break;
    }
    if (result == null) {
      if (resultStateUnknown) {
        markReconciliationRequired(taskId, claim, "上游已返回成功但结果取回或解析失败，需要核对上游请求");
      } else {
        if (unit!=null) return units.fail(taskId,claim,explicitRejection,"第 "+(unit+1)+" 张制作失败"
            +(rejectionDetail==null?"":"："+rejectionDetail));
        failClaimed(taskId, claim, "图片服务调用失败");
      }
      return true;
    }
    if (unit!=null) {
      var image=result.images().getFirst();
      try {
        return units.store(taskId,claim,unit,attempt,assetKey(taskId,unit,image.contentType()),image);
      } catch (IOException | RuntimeException unavailable) {
        markReconciliationRequired(taskId,claim,"第 "+(unit+1)+" 张结果已收到，需核对存储");
        return true;
      }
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
      ImageResultReceipt.clear(jdbc,taskId);
      new GenerationReviewPolicy(jdbc, settlement).apply(taskId);
    });
    return true;
  }

  private List<Map<String,Object>> credentialAtDispatch(UUID taskId,UUID claim,Object credential) {
    return jdbc.queryForList("""
        select k.encrypted_secret from generation_tasks t
        left join provider_credentials k on k.id=? and k.status='active'
        where t.id=? and t.claim_token=? and t.status='running'
          and t.claimed_at>=now()-interval '15 minutes'
        """,credential,taskId,claim);
  }

  private enum StartAttempt { STARTED, FULL, LOST }
  private StartAttempt tryStartEndpointAttempt(UUID taskId, UUID claim, Map<String, Object> endpoint,
      int attemptNo, Map<String, Object> task) {
    return tx.execute(ignored -> {
      if (jdbc.queryForList("select id from generation_tasks where id=? and claim_token=? and status='running' for update",taskId,claim).isEmpty()) return StartAttempt.LOST;
      if (!concurrencyGate.tryAdmitEndpoint(endpoint.get("endpoint_id"))) return StartAttempt.FULL;
      insertAttemptStarted(taskId, attemptNo, endpoint, task);
      return StartAttempt.STARTED;
    });
  }

  /**
   * Return a task to the durable queue when its fallback node is full. Persisting
   * the endpoint prevents a redelivery from calling the failed primary again.
   */
  private void parkForEndpointCapacity(UUID taskId, UUID claim, Map<String, Object> endpoint) {
    Integer parked = tx.execute(ignored -> {
      int changed=jdbc.update("""
        update generation_tasks
        set status='queued',claim_token=null,claimed_at=null,pending_failover_endpoint_id=?,updated_at=now()
        where id=? and claim_token=? and status='running'
        """, endpoint.get("endpoint_id"), taskId, claim);
      if (changed==1) units.park(taskId,claim);
      return changed;
    });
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
    markReconciliationRequired(taskId,claim,reason,invalidHtml,"storage");
  }

  private void markReconciliationRequired(UUID taskId, UUID claim, String reason, boolean invalidHtml, String code) {
    tx.executeWithoutResult(ignored -> {
      int changed = jdbc.update("update generation_tasks set status='reconciliation_required',failure_reason=?,claim_token=null,claimed_at=null,updated_at=now() where id=? and claim_token=? and status='running'",
          reason, taskId, claim);
      if (changed == 1) {
        units.stopUnknown(taskId);
        GenerationReconciliationService.schedule(jdbc, taskId, invalidHtml);
        if (jdbc.update("""
            update generation_image_receipts set state='waiting',failure_code=?,retry_at=now()+interval '15 seconds',updated_at=now()
            where task_id=? and state='received'
            """,code,taskId)==1)
          jdbc.update("""
              update generation_reconciliations set next_check_at=now()+interval '15 seconds'
              where task_id=? and resolved_at is null
              """,taskId);
        log.warn("Generation task {} scheduled for reconciliation", taskId);
      }
    });
  }

  private void insertAttemptStarted(UUID taskId, int attemptNo, Map<String, Object> endpoint, Map<String, Object> task) {
    jdbc.update("""
        insert into task_attempts(task_id,attempt_no,node_role,provider_code,provider_model_id,
            request_snapshot,response_status,error_type,error_message,duration_ms,failover_reason,model_endpoint_id,upstream_request_id,upstream_image_count,
            lifecycle_state,request_started_at,image_publication_id,image_publication_version,unit_index)
        values(?,?,?,?,?,?::jsonb,?,?,?,?,?,?,?,?,'started',now(),?,?,?)
        """, taskId, attemptNo, endpoint.get("role"), endpoint.get("provider_code"), endpoint.get("provider_model_id"),
        requestSnapshot(task),null,null,null,0,null,endpoint.get("endpoint_id"),null,null,
        task.get("image_publication_id"),task.get("image_publication_version"),task.get("unit_index"));
    if (task.get("unit_index") instanceof Integer unit) units.start(taskId,unit,attemptNo,(UUID)task.get("unit_lease"));
  }

  private boolean updateAttemptOutcome(UUID taskId, UUID claim, int attemptNo, Integer responseStatus, String errorType,
      String errorMessage, int durationMs, String failoverReason, String upstreamRequestId,
      Integer upstreamImageCount, String lifecycle, boolean responseReceived) {
    return jdbc.update("""
        update task_attempts set response_status=coalesce(response_status,?),error_type=?,error_message=?,duration_ms=?,failover_reason=?,
            upstream_request_id=coalesce(upstream_request_id,?),upstream_image_count=coalesce(upstream_image_count,?),
            lifecycle_state=case when lifecycle_state='response_received' then lifecycle_state else ? end,
            response_received_at=coalesce(response_received_at,case when ? then now() end)
        where task_id=? and attempt_no=?
          and exists(select 1 from generation_tasks where id=? and claim_token=? and status='running')
        """, responseStatus, errorType, errorMessage, durationMs, failoverReason, upstreamRequestId,
        upstreamImageCount, lifecycle, responseReceived, taskId, attemptNo, taskId, claim)==1;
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
      if (retrieval.downloadFailure!=null)
        return "上游已返回图片链接，"+ImageDownloadStatus.reason(retrieval.downloadFailure);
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
    if (failure instanceof HttpImageProvider.PublishedRejection rejected) return rejected.retryable;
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
          || message.startsWith("模型节点凭据已撤销")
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
    if (failure instanceof HttpImageProvider.PublishedRejection rejected && !rejected.retryable)
      return "上游确认拒绝此请求，不自动切备";
    if (!canFailOver(failure)) return "内部处理错误，不自动切备";
    return backupAvailable ? "符合自动切备条件，已尝试后续备用节点" : "符合自动切备条件，但没有可用的后续备用节点";
  }

  private static String assetKey(UUID taskId, int index) { return assetKey(taskId,index,"image/png"); }
  static String assetKey(UUID taskId, int index, String contentType) {
    String extension = switch(contentType) { case "image/jpeg"->"jpg"; case "image/webp"->"webp"; default->"png"; };
    return "generation/" + taskId + "/" + index + "." + extension;
  }

  private GptImage2Parameters.Parameters imageParameters(Map<String,Object> task,Map<String,Object> endpoint) {
    String ratio=(String)task.get("aspect_ratio"), resolution=(String)task.get("resolution");
    Object raw=task.get("image_parameters");
    String adapter=(String)endpoint.get("adapter");
    if (adapter!=null && !ImageAdapter.LEGACY.equals(adapter)) try {
      var profile=ImageProfile.of(adapter);
      var input=json.readTree(String.valueOf(raw));
      var price=json.readTree(String.valueOf(task.get("image_price")));
      Map<String,List<String>> fields=json.readValue((String)endpoint.get("option_fields"),
          new com.fasterxml.jackson.core.type.TypeReference<>() {});
      String quality=input.path("quality").asText(null),format=input.path("outputFormat").asText(null);
      var output=profile.validateOutput(fields,quality,format);
      String size=profile.size(ratio,resolution);
      int count=((Number)task.get("image_count")).intValue();
      if (profile.sequential()!=Boolean.TRUE.equals(task.get("per_image")) || !size.equals(input.path("size").asText()) || !fields.get("ratio").contains(ratio)
          || !fields.get("resolution").contains(resolution) || !fields.get("count").contains(Integer.toString(count))
          || input.hasNonNull("background") || input.hasNonNull("outputCompression")
          || !(referenceCount(task)>0?"reference":"text").equals(price.path("mode").asText())
          || count!=price.path("count").asInt())
        throw new IllegalArgumentException();
      if (profile!=ImageProfile.GPT26 && profile!=ImageProfile.QWEN) {
        // Old snapshots may pin the first reference or square fallback. New automatic requests
        // leave the aspect ratio with the model and never rewrite a historical task.
        String selected=input.path("selectedAspectRatio").asText();
        String source=input.path("ratioSource").asText();
        String tier=switch (source) {
          case "prompt" -> ratio;
          case "selection" -> {
            if (!ratio.equals(selected)) throw new IllegalArgumentException();
            yield selected;
          }
          case "model" -> {
            if (!"自动".equals(selected) || !selected.equals(ratio) || !"auto".equals(size)) throw new IllegalArgumentException();
            yield selected;
          }
          case "first_reference","default" -> {
            if (!"自动".equals(selected) || (referenceCount(task)>0)!=source.equals("first_reference"))
              throw new IllegalArgumentException();
            yield selected;
          }
          default -> throw new IllegalArgumentException();
        };
        var values=new java.util.HashMap<>(output.priceFields());
        values.put("ratio",tier);
        values.put("resolution",resolution);
        values.put("references",Integer.toString(referenceCount(task)));
        values.put("mode",price.path("mode").asText());
        var axes=List.of(json.readValue((String)endpoint.get("price_axes"),String[].class));
        if (!fields.get("ratio").contains(selected) || !"independent".equals(price.path("source").asText())
            || !String.valueOf(endpoint.get("draft_version")).equals(price.path("revision").asText())
            || !DraftPricing.specification(axes,values).equals(price.path("spec").asText()))
          throw new IllegalArgumentException();
      }
      return new GptImage2Parameters.Parameters(size,resolution,quality,format,null,null);
    } catch (Exception invalid) { throw new IllegalStateException("Task image parameter snapshot is invalid"); }
    if (raw==null) return com.dreamspace.shared.images.GptImage2Parameters.normalize(ratio,resolution,null,null,null,null);
    try {
      var node=json.readTree(String.valueOf(raw));
      return com.dreamspace.shared.images.GptImage2Parameters.normalize(ratio,resolution,
          node.path("quality").asText("auto"),node.path("outputFormat").asText("png"),
          node.path("outputCompression").isInt()?node.path("outputCompression").intValue():null,
          node.path("background").asText("opaque"));
    } catch (Exception invalid) { throw new IllegalStateException("Task image parameter snapshot is invalid"); }
  }

  private List<ImageProvider.ReferenceImage> loadReferences(UUID taskId,Map<String,Object> task,
                                                              Map<String,Object> endpoint) throws IOException {
    int count=referenceCount(task);
    if (count==0) return List.of();
    var adapter=(String)endpoint.get("adapter");
    var policy=adapter==null || "gpt_image_2".equals(adapter)?ReferencePolicy.legacy():
        ReferencePolicy.of(adapter,json.readValue((String)endpoint.get("reference_mode"),ModelDraft.Choice.class));
    if (count>policy.maxReferences()) throw new IllegalStateException("Too many references");
    var rows=jdbc.queryForList("""
        select coalesce(b.position,1) as pos,r.object_key,r.content_type,r.sha256,
               r.pixel_width,r.pixel_height,r.byte_size,r.reference_key
        from generation_tasks t
        left join generation_task_references b on b.task_id=t.id and b.user_id=t.user_id
        join generation_reference_uploads r on r.user_id=t.user_id and
             (case when t.reference_count is null then r.reference_key=t.reference_object_key else r.id=b.upload_id end)
        where t.id=? and r.deleted_at is null and (r.expires_at is null or r.expires_at>now())
        order by pos
        """,taskId);
    if (rows.size()!=count) throw new IllegalStateException("Missing reference");
    var references=new ArrayList<ImageProvider.ReferenceImage>(count);
    long total=0;
    for (var row:rows) {
      int width=((Number)row.get("pixel_width")).intValue(),height=((Number)row.get("pixel_height")).intValue();
      long length=((Number)row.get("byte_size")).longValue();
      String mime=(String)row.get("content_type");
      total+=length;
      if (((Number)row.get("pos")).intValue()!=references.size()+1 || total>policy.totalBytes()
          || count==1 && !row.get("reference_key").equals(task.get("reference_object_key"))
          || !policy.allowsFile(mime,width,height,length)) throw new IllegalStateException("Invalid reference metadata");
      byte[] bytes;
      try (var input=storage.get((String)row.get("object_key"))) { bytes=input.readNBytes((int)length+1); }
      if (bytes.length!=length || !sha256(bytes).equals(row.get("sha256"))) throw new IllegalStateException("Invalid reference content");
      var metadata=ImagePayloadValidator.validate(bytes);
      if (!metadata.contentType().equals(mime) || width!=metadata.width() || height!=metadata.height())
        throw new IllegalStateException("Invalid image type or dimensions");
      references.add(new ImageProvider.ReferenceImage(bytes,mime));
    }
    return List.copyOf(references);
  }

  static String sha256(byte[] bytes) {
    try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
    catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
  }

  private String requestSnapshot(Map<String, Object> task) {
    try {
      var snapshot=new java.util.LinkedHashMap<String,Object>();
      if (task.get("unit_index")!=null) snapshot.put("unitIndex",task.get("unit_index"));
      else snapshot.put("prompt",task.get("prompt"));
      snapshot.put("aspectRatio",task.get("aspect_ratio"));
      snapshot.put("resolution",task.get("resolution")); snapshot.put("count",task.get("unit_index")==null?task.get("image_count"):1);
      snapshot.put("imageParameters",task.get("image_parameters"));
      snapshot.put("hasReferenceImage",referenceCount(task)>0);
      snapshot.put("referenceCount",referenceCount(task));
      return json.writeValueAsString(snapshot);
    } catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid request snapshot"); }
  }
}
