package com.dreamspace.admin.operations;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import com.dreamspace.admin.generation.TaskSpecProjection;
import java.nio.file.Path;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.dreamspace.shared.storage.ObjectStorage;
import com.dreamspace.shared.storage.StorageDiagnostics;
import com.dreamspace.shared.storage.StorageProperties;

@RestController
@RequestMapping("/api/admin/operations")
public class OperationsAdminController {
  private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
  private final JdbcTemplate jdbc;
  private final StringRedisTemplate redis;
  private final long queueLeaseSeconds;
  private final StorageDiagnostics storageDiagnostics;
  private final PostgresBackupDiagnostics postgresBackupDiagnostics;
  private final ProductionConfigPreflight productionConfigPreflight;
  private OperationsAlertNotificationService alertNotificationService;
  private InstanceMetricsCollector instanceMetricsCollector = new InstanceMetricsCollector();
  private Boolean notificationSchemaAvailable;
  public OperationsAdminController(JdbcTemplate jdbc){
    this(jdbc, null, 60L, new StorageProperties("local", ".runtime/objects", "dreamspace", ""), null, false, ".runtime/backups/postgres", "dreamspace_dev", "", "ChangeMe2099!", "dev-only-change-this-key", "dreamspace:generation:tasks", "generation-workers", 10, 60);
  }
  public OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis, long queueLeaseSeconds){
    this(jdbc, redis, queueLeaseSeconds, new StorageProperties("local", ".runtime/objects", "dreamspace", ""), null, false, ".runtime/backups/postgres", "dreamspace_dev", "", "ChangeMe2099!", "dev-only-change-this-key", "dreamspace:generation:tasks", "generation-workers", 10, Math.toIntExact(queueLeaseSeconds));
  }
  public OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis, long queueLeaseSeconds,
      StorageProperties storageProperties, ObjectStorage objectStorage){
    this(jdbc, redis, queueLeaseSeconds, storageProperties, objectStorage, true, ".runtime/backups/postgres", "dreamspace_dev", "", "ChangeMe2099!", "dev-only-change-this-key", "dreamspace:generation:tasks", "generation-workers", 10, Math.toIntExact(queueLeaseSeconds));
  }
  /** Compatibility constructor retained for focused HTTP tests and existing callers. */
  public OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis, long queueLeaseSeconds,
      StorageProperties storageProperties, ObjectStorage objectStorage, String backupDirectory, String backupDatabaseName){
    this(jdbc, redis, queueLeaseSeconds, storageProperties, objectStorage, true, backupDirectory, backupDatabaseName,
        "", "", "", "dreamspace:generation:tasks", "generation-workers", 10, Math.toIntExact(queueLeaseSeconds));
  }
  @Autowired
  public OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis,
      @Value("${dream-space.queue.lease-seconds:60}") long queueLeaseSeconds,
      StorageProperties storageProperties, ObjectStorage objectStorage,
      @Value("${dream-space.backup.directory:.runtime/backups/postgres}") String backupDirectory,
      @Value("${PGDATABASE:${DATABASE_NAME:dreamspace_dev}}") String backupDatabaseName,
      @Value("${dream-space.backup.max-age-hours:}") String backupMaxAgeHours,
      @Value("${dream-space.admin.credential-encryption-key:}") String credentialEncryptionKey,
      @Value("${dream-space.admin.credential-encryption-key-previous:}") String previousCredentialKeys,
      @Value("${dream-space.admin.password:}") String adminPassword,
      @Value("${dream-space.admin.signing-key:}") String adminSigningKey,
      @Value("${dream-space.queue.stream:dreamspace:generation:tasks}") String queueStream,
      @Value("${dream-space.queue.consumer-group:generation-workers}") String queueGroup,
      @Value("${dream-space.queue.batch-size:10}") int queueBatchSize,
      @Value("${dream-space.concurrency.per-user:2}") int perUserConcurrency,
      @Value("${dream-space.concurrency.per-node:8}") int perNodeConcurrency,
      @Value("${dream-space.concurrency.platform:32}") int platformConcurrency,
      @Value("${QUEUE_WORKER_CONCURRENCY:${dream-space.queue.worker-concurrency:${dream-space.concurrency.per-node:4}}}") int workerConcurrency){
    this(jdbc, redis, queueLeaseSeconds, storageProperties, objectStorage, true, backupDirectory, backupDatabaseName,
        credentialEncryptionKey, adminPassword, adminSigningKey, queueStream, queueGroup, queueBatchSize, Math.toIntExact(queueLeaseSeconds),
        perUserConcurrency, perNodeConcurrency, platformConcurrency, workerConcurrency, previousCredentialKeys, backupMaxAgeHours);
  }
  private OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis, long queueLeaseSeconds,
      StorageProperties storageProperties, ObjectStorage objectStorage, boolean storageEnabled,
      String backupDirectory, String backupDatabaseName, String credentialEncryptionKey, String adminPassword,
      String adminSigningKey, String queueStream, String queueGroup, int queueBatchSize, int configuredLeaseSeconds){
    this(jdbc, redis, queueLeaseSeconds, storageProperties, objectStorage, storageEnabled, backupDirectory, backupDatabaseName,
        credentialEncryptionKey, adminPassword, adminSigningKey, queueStream, queueGroup, queueBatchSize, configuredLeaseSeconds, 2, 8, 32, 4, "");
  }
  private OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis, long queueLeaseSeconds,
      StorageProperties storageProperties, ObjectStorage objectStorage, boolean storageEnabled,
      String backupDirectory, String backupDatabaseName, String credentialEncryptionKey, String adminPassword,
      String adminSigningKey, String queueStream, String queueGroup, int queueBatchSize, int configuredLeaseSeconds,
      int perUserConcurrency, int perNodeConcurrency, int platformConcurrency, int workerConcurrency, String previousCredentialKeys){
    this(jdbc, redis, queueLeaseSeconds, storageProperties, objectStorage, storageEnabled, backupDirectory, backupDatabaseName,
        credentialEncryptionKey, adminPassword, adminSigningKey, queueStream, queueGroup, queueBatchSize, configuredLeaseSeconds,
        perUserConcurrency, perNodeConcurrency, platformConcurrency, workerConcurrency, previousCredentialKeys, "");
  }
  private OperationsAdminController(JdbcTemplate jdbc, StringRedisTemplate redis, long queueLeaseSeconds,
      StorageProperties storageProperties, ObjectStorage objectStorage, boolean storageEnabled,
      String backupDirectory, String backupDatabaseName, String credentialEncryptionKey, String adminPassword,
      String adminSigningKey, String queueStream, String queueGroup, int queueBatchSize, int configuredLeaseSeconds,
      int perUserConcurrency, int perNodeConcurrency, int platformConcurrency, int workerConcurrency, String previousCredentialKeys,
      String backupMaxAgeHours){
    this.jdbc=jdbc; this.redis=redis; this.queueLeaseSeconds=Math.max(1L,queueLeaseSeconds);
    this.storageDiagnostics=new StorageDiagnostics(storageProperties, objectStorage, storageEnabled);
    this.postgresBackupDiagnostics=new PostgresBackupDiagnostics(Path.of(backupDirectory), backupDatabaseName, backupMaxAgeHours, java.time.Clock.systemUTC());
    this.productionConfigPreflight=new ProductionConfigPreflight(storageProperties, Path.of(backupDirectory), credentialEncryptionKey, previousCredentialKeys, adminPassword, adminSigningKey, queueStream, queueGroup, queueBatchSize, configuredLeaseSeconds,
        perUserConcurrency, perNodeConcurrency, platformConcurrency, workerConcurrency);
  }
  @Autowired
  void setAlertNotificationService(OperationsAlertNotificationService service) {
    this.alertNotificationService = service;
  }
  @Autowired(required = false)
  void setInstanceMetricsCollector(InstanceMetricsCollector collector) {
    this.instanceMetricsCollector = collector;
  }
  @GetMapping("/pricing") public Map<String,Object> pricing(){throw new ResponseStatusException(HttpStatus.GONE,"资费配置已移至系统设置，请刷新页面后操作");}
  @PutMapping("/pricing") @Transactional public Map<String,Object> updatePricing(@RequestBody PricingRequest r){
    throw new ResponseStatusException(HttpStatus.GONE,"资费配置已移至系统设置，请刷新页面后操作");
  }
  @GetMapping("/reconciliation") public Map<String,Object> reconciliation(){
    LocalDate today=LocalDate.now(ZONE);
    OffsetDateTime start=today.atStartOfDay(ZONE).toOffsetDateTime(), end=today.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
    long todayRecharge=number("select coalesce(sum(points),0) from credit_transactions where type='recharge' and created_at>=? and created_at<?",start,end);
    long todayGranted=number("select coalesce(sum(granted_points),0) from credit_grants where created_at>=? and created_at<?",start,end);
    long charges=number("select coalesce(sum(points),0) from credit_transactions where type='charge' and created_at>=? and created_at<?",start,end);
    long todayRefunded=number("select coalesce(sum(points),0) from credit_transactions where type='payment_refund' and created_at>=? and created_at<?",start,end);
    long outstandingRefundHeld=number("select coalesce(sum(refund_held_points),0) from credit_accounts");
    long todayEnding=number("select coalesce(sum(available_points+frozen_points+refund_held_points),0) from credit_accounts");
    long yesterdayEnding=number("""
        select coalesce((select sum(granted_points) from credit_grants where created_at < ?),0)
          - coalesce((select sum(points) from credit_transactions where type='charge' and created_at < ?),0)
          - coalesce((select sum(points) from credit_transactions where type='payment_refund' and created_at < ?),0)
        """,start,start,start);
    long expected=yesterdayEnding+todayGranted-charges-todayRefunded;
    long unsupportedMovements=number("select coalesce(sum(points),0) from credit_transactions where type in ('adjustment','refund')");
    return Map.ofEntries(Map.entry("date",today.toString()),Map.entry("yesterdayEndingPoints",yesterdayEnding),
        Map.entry("todayRechargePoints",todayRecharge),Map.entry("todayGrantedPoints",todayGranted),Map.entry("todayChargedPoints",charges),
        Map.entry("todayRefundedPoints",todayRefunded),Map.entry("outstandingRefundHeldPoints",outstandingRefundHeld),
        Map.entry("todayEndingPoints",todayEnding),Map.entry("expectedEndingPoints",expected),Map.entry("difference",todayEnding-expected),
        Map.entry("unreconciledAdjustmentRefundPoints",unsupportedMovements),
        Map.entry("balanced",todayEnding==expected && unsupportedMovements==0));
  }

  /**
   * Read-only operational snapshot for the admin console. It deliberately does not
   * mutate leases, queues, tasks, or ledger rows. Counts are database evidence;
   * Redis is probed only with PING and no key/value is returned.
   */
  @GetMapping("/runtime-health") public Map<String,Object> runtimeHealth(){
    Map<String,Object> redisHealth=probeRedis();
    try {
      OffsetDateTime staleBefore=OffsetDateTime.now(ZONE).minusSeconds(queueLeaseSeconds);
      long queued=count("select count(*) from generation_tasks where status='queued'");
      long running=count("select count(*) from generation_tasks where status='running'");
      long reconciliation=count("select count(*) from generation_tasks where status='reconciliation_required'");
      long staleRunning=count("select count(*) from generation_tasks where status='running' and updated_at<?",staleBefore);
      OffsetDateTime oldestQueued=timestamp("select min(created_at) from generation_tasks where status='queued'");
      OffsetDateTime oldestRunning=timestamp("select min(updated_at) from generation_tasks where status='running'");
      long unpublishedOutbox=count("select count(*) from outbox_events where published_at is null");
      long failedOutbox=count("select count(*) from outbox_events where published_at is null and (publish_attempts>0 or last_error is not null)");
      OffsetDateTime oldestOutbox=timestamp("select min(occurred_at) from outbox_events where published_at is null");
      long pendingInbox=count("select count(*) from inbox_events where processed_at is null");
      long failedInbox=count("select count(*) from inbox_events where processed_at is null and last_error is not null");
      OffsetDateTime oldestInbox=timestamp("select min(received_at) from inbox_events where processed_at is null");
      OffsetDateTime recentSince=OffsetDateTime.now(ZONE).minusHours(24);
      long recentFailures=count("select count(*) from generation_tasks where status in ('failed','partially_succeeded') and updated_at>=?",recentSince);
      Map<String,Object> consistency=generationConsistency(recentSince);
      List<Map<String,Object>> failuresByNode=jdbc.queryForList("""
        select a.node_role,count(*) as failures
        from task_attempts a join generation_tasks t on t.id=a.task_id
        where a.error_type is not null and a.created_at>=?
        group by a.node_role order by a.node_role
        """,recentSince);
      List<Map<String,Object>> endpoints=jdbc.queryForList("""
        select m.code as model_code,coalesce(v.display_name,m.display_name) display_name,e.role,e.node_name,e.health_status,
               e.enabled,e.last_checked_at,e.last_failure_reason
        from model_endpoints e join models m on m.id=e.model_id
        left join image_publications a on a.model_id=m.id
        left join image_publication_versions v on v.publication_id=a.id and v.version=a.current_version
        where not exists(select from model_archives x where x.model_id=m.id)
        order by m.code,e.role
        """);
      Map<String,Object> storage=storageDiagnostics.snapshot(false);
      String status=overallStatus(queued,running,reconciliation,staleRunning,unpublishedOutbox,failedOutbox,pendingInbox,failedInbox,recentFailures,consistency,endpoints,redisHealth,storage);
      Map<String,Object> queue=new LinkedHashMap<>();
      queue.put("queued",queued); queue.put("running",running); queue.put("reconciliationRequired",reconciliation); queue.put("staleRunning",staleRunning);
      queue.put("oldestQueuedAt",oldestQueued); queue.put("oldestRunningUpdatedAt",oldestRunning);
      Map<String,Object> outbox=new LinkedHashMap<>();
      outbox.put("unpublished",unpublishedOutbox); outbox.put("failed",failedOutbox); outbox.put("oldestOccurredAt",oldestOutbox);
      Map<String,Object> inbox=new LinkedHashMap<>();
      inbox.put("pending",pendingInbox); inbox.put("failed",failedInbox); inbox.put("oldestReceivedAt",oldestInbox);
      Map<String,Object> result=new LinkedHashMap<>();
      result.put("status",status); result.put("checkedAt",OffsetDateTime.now(ZONE)); result.put("leaseSeconds",queueLeaseSeconds);
      result.put("queue",queue); result.put("outbox",outbox); result.put("inbox",inbox);
      result.put("recentFailures24h",recentFailures); result.put("failuresByNode24h",failuresByNode);
      result.put("generationConsistency",consistency);
      result.put("endpoints",endpoints); result.put("storage",storage);
      result.put("dependencies",List.of(Map.of("name","database","status","healthy"),redisHealth,
          Map.of("name","object-storage","status",storage.get("status"),"message",storage.get("message"))));
      return result;
    } catch (DataAccessException e) {
      return runtimeUnavailable(redisHealth);
    }
  }

  @GetMapping("/monitor/snapshot") public Map<String,Object> monitorSnapshot(){
    Map<String,Object> result=new LinkedHashMap<>(runtimeHealth());
    result.put("observedAt",result.get("checkedAt"));
    result.put("freshness", "unavailable".equals(result.get("dataStatus")) ? "unavailable" : "current");
    result.put("scope", "global");
    result.put("instanceMetrics", instanceMetricsCollector==null ? Map.of("status","unavailable","sampleCount",0,"history",List.of()) : instanceMetricsCollector.snapshot());
    return result;
  }

  @GetMapping("/monitor/instances") public Map<String,Object> monitorInstances(){
    OffsetDateTime observedAt=OffsetDateTime.now(ZONE);
    try {
      List<Map<String,Object>> instances=jdbc.queryForList("""
          select * from (select distinct on (instance_id) instance_id,observed_at,uptime_ms,heap_used_bytes,heap_committed_bytes,
                 heap_max_bytes,thread_count,daemon_thread_count,process_cpu_load,system_cpu_load
            from operations_instance_metric_samples
           where observed_at>=? order by instance_id,observed_at desc) latest order by observed_at desc,instance_id limit 100
          """,observedAt.minusDays(1));
      List<Map<String,Object>> annotated=new ArrayList<>();
      for(Map<String,Object> instance:instances){
        Map<String,Object> row=new LinkedHashMap<>(instance);
        Object timestamp=row.get("observed_at");
        Instant instant=timestamp instanceof java.sql.Timestamp t?t.toInstant():timestamp instanceof OffsetDateTime t?t.toInstant():null;
        long age=instant==null?-1:Math.max(0,Duration.between(instant,observedAt.toInstant()).getSeconds());
        row.put("age_seconds",age<0?null:age);
        row.put("status",age<0?"unknown":age>180?"stale":"current");
        annotated.add(row);
      }
      return Map.of("status","available","observedAt",observedAt,"freshnessSeconds",180,"instances",annotated);
    } catch (DataAccessException optionalMigrationMissing) {
      return Map.of("status","unavailable","observedAt",observedAt,"freshnessSeconds",180,"instances",List.of());
    }
  }

  // Preserve the existing Java call contract while adding bounded minute windows to HTTP.
  public Map<String,Object> monitorTrends(int windowHours, String granularity) {
    return monitorTrends(windowHours, granularity, null);
  }

  @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  @GetMapping("/monitor/trends") public Map<String,Object> monitorTrends(
      @RequestParam(defaultValue="24") int windowHours, @RequestParam(defaultValue="hour") String granularity,
      @RequestParam(required=false) Integer windowMinutes){
    int minutes=monitorWindow(windowHours,windowMinutes);
    if(!Set.of("minute","hour","day").contains(granularity)
        || "minute".equals(granularity)&&minutes>60) throw bad("按分钟查询最多支持 60 分钟，请切换为小时粒度");
    OffsetDateTime until=OffsetDateTime.now(ZONE);
    OffsetDateTime since=until.minusMinutes(minutes);
    // Each fact is aggregated independently before joining; messages never multiply attempts.
    String bucket="date_trunc('"+granularity+"',%s at time zone 'Asia/Shanghai') at time zone 'Asia/Shanghai'";
    String sql="with buckets as (select generate_series("+bucket.formatted("?::timestamptz")+","+bucket.formatted("?::timestamptz")+",interval '1 "+granularity+"') bucket), "
      +"attempts as (select "+bucket.formatted("created_at")+" bucket,count(*) requests,"
      +"count(*) filter(where error_type is not null or response_status>=400) errors,"
      +"count(*) filter(where error_type is null and response_status between 200 and 299) successes,"
      +"count(*) filter(where error_type is not null or response_status is not null) completed,"
      +"percentile_cont(0.50) within group(order by duration_ms) filter(where duration_ms>=0 and (response_status is not null or error_type is not null)) p50_ms,"
      +"percentile_cont(0.95) within group(order by duration_ms) filter(where duration_ms>=0 and (response_status is not null or error_type is not null)) p95_ms "
      +"from task_attempts where created_at>=? and created_at<? group by 1), "
      +"tasks as (select "+bucket.formatted("created_at")+" bucket,count(*) generation_tasks from generation_tasks where created_at>=? and created_at<? group by 1), "
      +"sent as (select "+bucket.formatted("occurred_at")+" bucket,count(*) outbox_messages from outbox_events where occurred_at>=? and occurred_at<? group by 1), "
      +"received as (select "+bucket.formatted("received_at")+" bucket,count(*) inbox_messages from inbox_events where received_at>=? and received_at<? group by 1) "
      +"select b.bucket,coalesce(a.requests,0) requests,coalesce(a.errors,0) errors,coalesce(a.successes,0) successes,coalesce(a.completed,0) completed,"
      +"a.p50_ms,a.p95_ms,coalesce(t.generation_tasks,0) generation_tasks,coalesce(s.outbox_messages,0) outbox_messages,coalesce(r.inbox_messages,0) inbox_messages "
      +"from buckets b left join attempts a using(bucket) left join tasks t using(bucket) left join sent s using(bucket) left join received r using(bucket) order by b.bucket";
    List<Map<String,Object>> points=jdbc.queryForList(sql,since,until,since,until,since,until,since,until,since,until);
    Map<String,Object> summary=new LinkedHashMap<>(jdbc.queryForMap("""
        select count(*) requests,
          count(*) filter(where error_type is not null or response_status>=400) errors,
          count(*) filter(where error_type is null and response_status between 200 and 299) successes,
          count(*) filter(where error_type is not null or response_status is not null) completed,
          percentile_cont(0.50) within group(order by duration_ms) filter(where duration_ms>=0 and (response_status is not null or error_type is not null)) p50_ms,
          percentile_cont(0.95) within group(order by duration_ms) filter(where duration_ms>=0 and (response_status is not null or error_type is not null)) p95_ms
        from task_attempts where created_at>=? and created_at<?
        """,since,until));
    summary.put("generationTasks",count("select count(*) from generation_tasks where created_at>=? and created_at<?",since,until));
    summary.put("outboxMessages",count("select count(*) from outbox_events where occurred_at>=? and occurred_at<?",since,until));
    summary.put("inboxMessages",count("select count(*) from inbox_events where received_at>=? and received_at<?",since,until));
    Map<String,Object> result=new LinkedHashMap<>();
    result.put("windowHours",minutes/60.0); result.put("windowMinutes",minutes); result.put("granularity",granularity);
    result.put("from",since); result.put("to",until); result.put("observedAt",until); result.put("computedAt",OffsetDateTime.now(ZONE));
    result.put("timezone","Asia/Shanghai"); result.put("scope","global");
    result.put("points",points); result.put("summary",summary); result.put("status","available");
    return result;
  }

  public Map<String,Object> monitorErrors(int windowHours) { return monitorErrors(windowHours,null); }

  @Transactional(readOnly=true, isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
  @GetMapping("/monitor/errors") public Map<String,Object> monitorErrors(
      @RequestParam(defaultValue="24") int windowHours, @RequestParam(required=false) Integer windowMinutes){
    int minutes=monitorWindow(windowHours,windowMinutes);
    OffsetDateTime until=OffsetDateTime.now(ZONE),since=until.minusMinutes(minutes);
    List<Map<String,Object>> byType=jdbc.queryForList("select coalesce(error_type,'http_error') error_type,count(*) errors from task_attempts where created_at>=? and created_at<? and (error_type is not null or response_status>=400) group by error_type order by errors desc,error_type limit 20",since,until);
    List<Map<String,Object>> byNode=jdbc.queryForList("select node_role,count(*) requests,count(*) filter(where error_type is not null or response_status>=400) errors,count(*) filter(where error_type is null and response_status between 200 and 299) successes,count(*) filter(where error_type is not null or response_status is not null) completed,percentile_cont(0.95) within group(order by duration_ms) filter(where duration_ms>=0 and (response_status is not null or error_type is not null)) p95_ms from task_attempts where created_at>=? and created_at<? group by node_role order by node_role",since,until);
    return Map.of("windowHours",minutes/60.0,"windowMinutes",minutes,"from",since,"to",until,"observedAt",until,"timezone","Asia/Shanghai","byErrorType",byType,"byNode",byNode,"status","available");
  }

  private int monitorWindow(int hours,Integer minutes) {
    if(hours<1||hours>168||minutes!=null&&(minutes<5||minutes>10080)) throw bad("监控时间窗口应为 5 分钟至 7 天");
    return minutes==null?hours*60:minutes;
  }

  /**
   * Read-only evidence for the generation result chain. These counters are deliberately
   * computed from persisted rows and never repair or settle business data. The recent
   * window is used for operational alerting so historical lifecycle rows do not create
   * a permanent incident after the lifecycle migration.
   */
  private Map<String,Object> generationConsistency(OffsetDateTime recentSince) {
    Map<String,Object> result=new LinkedHashMap<>();
    result.put("windowHours",24);
    result.put("upstreamShortResults24h",count("""
        select count(*) from task_attempts a join generation_tasks t on t.id=a.task_id
        where a.created_at>=? and a.upstream_image_count is not null
          and a.upstream_image_count < t.image_count
        """,recentSince));
    result.put("upstreamOverResults24h",count("""
        select count(*) from task_attempts a join generation_tasks t on t.id=a.task_id
        where a.created_at>=? and a.upstream_image_count is not null
          and a.upstream_image_count > t.image_count
        """,recentSince));
    result.put("terminalAssetCountMismatch24h",count("""
        select count(*) from generation_tasks t
        where t.updated_at>=? and t.status in ('succeeded','partially_succeeded')
          and (
            (t.status='succeeded' and (select count(*) from generation_assets a where a.task_id=t.id) <> coalesce(t.image_count,t.clip_count))
            or (t.status='partially_succeeded' and (select count(*) from generation_assets a where a.task_id=t.id) < 1)
          )
        """,recentSince));
    result.put("terminalChargeMismatch24h",count("""
        select count(*) from generation_tasks t
        where t.updated_at>=? and t.status in ('succeeded','partially_succeeded')
          and t.charged_points <> (
            select count(*) * case when t.media_type='video' then t.reserved_points else t.image_cost_points end from generation_assets a
            where a.task_id=t.id and a.review_status='approved'
          )
        """,recentSince));
    result.put("terminalNonFinalAttempts24h",count("""
        select count(*) from task_attempts a join generation_tasks t on t.id=a.task_id
        where t.updated_at>=? and t.status in ('succeeded','partially_succeeded','failed','rejected','cancelled')
          and a.lifecycle_state not in ('failed','assets_persisted')
          and not exists(select 1 from generation_reconciliations r where r.task_id=t.id and r.resolved_at is not null)
        """,recentSince));
    result.put("historicalNonFinalAttempts",count("""
        select count(*) from task_attempts a join generation_tasks t on t.id=a.task_id
        where t.status in ('succeeded','partially_succeeded','failed','rejected','cancelled')
          and a.lifecycle_state not in ('failed','assets_persisted')
          and not exists(select 1 from generation_reconciliations r where r.task_id=t.id and r.resolved_at is not null)
        """));
    long recentMismatch=longValue(result.get("upstreamOverResults24h"))
        +longValue(result.get("terminalAssetCountMismatch24h"))
        +longValue(result.get("terminalChargeMismatch24h"))
        +longValue(result.get("terminalNonFinalAttempts24h"));
    result.put("recentMismatchCount",recentMismatch);
    result.put("status",recentMismatch==0?"healthy":"warning");
    return result;
  }

  /** Returns configuration state by default; probe=true performs only a read-only HEAD/exists check. */
  @GetMapping("/storage-diagnostics") public Map<String,Object> storageDiagnostics(
      @RequestParam(defaultValue="false") boolean probe) {
    return storageDiagnostics.snapshot(probe);
  }

  /**
   * Read-only inventory of asset retention state. It intentionally does not
   * delete objects, update expiry timestamps, or change task/review/ledger rows.
   * The retention policy is still a product decision; this endpoint only makes
   * the current database evidence visible before an eventual cleanup workflow.
   */
  @GetMapping("/postgres-backup-diagnostics") public Map<String,Object> postgresBackupDiagnostics() {
    return postgresBackupDiagnostics.snapshot();
  }

  /** Read-only production configuration preflight; never exposes secret values or mutates state. */
  @GetMapping("/production-config-preflight") public Map<String,Object> productionConfigPreflight() {
    return productionConfigPreflight.snapshot(jdbc);
  }

  @GetMapping("/storage-lifecycle-diagnostics") public Map<String,Object> storageLifecycleDiagnostics() {
    Map<String,Object> row = jdbc.queryForMap("""
        select count(*) as total_assets,
               count(*) filter (where expires_at <= now()) as expired_assets,
               count(*) filter (where expires_at > now() and expires_at <= now() + interval '7 days') as expiring_within_7_days,
               count(*) filter (where expires_at >= timestamptz '2099-12-31 23:59:59+08') as long_retention_assets,
               min(expires_at) filter (where expires_at <= now()) as oldest_expired_at,
               max(created_at) as latest_asset_created_at
          from generation_assets
        """);
    Map<String,Object> result = new LinkedHashMap<>();
    result.put("checkedAt", OffsetDateTime.now(ZONE));
    result.put("totalAssets", numberValue(row.get("total_assets")));
    result.put("expiredAssets", numberValue(row.get("expired_assets")));
    result.put("expiringWithin7Days", numberValue(row.get("expiring_within_7_days")));
    result.put("longRetentionAssets", numberValue(row.get("long_retention_assets")));
    result.put("oldestExpiredAt", row.get("oldest_expired_at"));
    result.put("latestAssetCreatedAt", row.get("latest_asset_created_at"));
    result.put("readOnly", true);
    result.put("message", "仅统计到期状态，不会删除对象或修改任何业务数据");
    return result;
  }

  /**
   * Keep operational incidents durable even when no administrator has the
   * operations page open. This job only upserts the operations_alerts table;
   * it never claims, retries, settles, or otherwise mutates generation or
   * ledger data. The UI endpoint below remains available for an on-demand
   * refresh and query.
   */
  @Scheduled(
      fixedDelayString = "${dream-space.operations.alert-refresh-ms:30000}",
      initialDelayString = "${dream-space.operations.alert-initial-delay-ms:10000}")
  public void refreshAlertsScheduled() {
    runJobEvidence("alert-collector", () -> {
      try {
      Map<String,Object> snapshot = runtimeHealth();
      synchronizeAlerts(alertCandidates(snapshot));
    } catch (DataAccessException ignored) {
      // The database outage itself is represented by the next successful
      // refresh; never let a diagnostics job affect the API scheduler.
    } catch (RuntimeException ignored) {
      // Diagnostics must be best-effort and must not stop future executions.
      }
    });
  }

  private void runJobEvidence(String jobName, Runnable work) {
    UUID id = UUID.randomUUID();
    OffsetDateTime started = OffsetDateTime.now(ZONE);
    String status = "succeeded", error = null;
    try { work.run(); }
    catch (RuntimeException failure) { status = "failed"; error = failure.getClass().getSimpleName() + ": " + String.valueOf(failure.getMessage()); throw failure; }
    finally {
      try {
        jdbc.update("insert into operations_job_runs(id,service_name,job_name,instance_id,started_at,finished_at,status,duration_ms,error_summary) values (?,?,?,?,?,now(),?,?,?)",
            id, "admin-api", jobName, instanceMetricsCollector.snapshot().getOrDefault("instanceId", "admin-api"), started, status,
            Math.max(0, java.time.Duration.between(started, OffsetDateTime.now(ZONE)).toMillis()), error == null ? null : error.substring(0, Math.min(500, error.length())));
      } catch (DataAccessException ignored) { }
    }
  }

  @GetMapping("/monitor/jobs") public Map<String,Object> monitorJobs(@RequestParam(defaultValue="24") int windowHours,
      @RequestParam(defaultValue="100") int limit) {
    if (windowHours < 1 || windowHours > 168 || limit < 1 || limit > 100) throw bad("作业查询范围无效");
    OffsetDateTime observedAt = OffsetDateTime.now(ZONE), since = observedAt.minusHours(windowHours);
    try {
      return Map.of("status", "available", "windowHours", windowHours, "observedAt", observedAt, "jobs",
          jdbc.queryForList("select service_name,job_name,instance_id,started_at,finished_at,status,duration_ms,error_summary from operations_job_runs where started_at>=? order by started_at desc limit ?", since, limit));
    } catch (DataAccessException missingOptionalTable) {
      return Map.of("status", "unavailable", "windowHours", windowHours, "observedAt", observedAt, "jobs", List.of());
    }
  }

  @GetMapping("/monitor/lifecycle") public Map<String,Object> monitorLifecycle(@RequestParam(defaultValue="24") int windowHours,
      @RequestParam(defaultValue="100") int limit) {
    if (windowHours < 1 || windowHours > 168 || limit < 1 || limit > 100) throw bad("生命周期查询范围无效");
    OffsetDateTime observedAt = OffsetDateTime.now(ZONE), since = observedAt.minusHours(windowHours);
    try {
      return Map.of("status", "available", "windowHours", windowHours, "observedAt", observedAt, "events",
          jdbc.queryForList("select id,task_id,from_status,to_status,occurred_at,source from generation_task_lifecycle_events where occurred_at>=? order by occurred_at desc limit ?", since, limit));
    } catch (DataAccessException missingOptionalTable) {
      return Map.of("status", "unavailable", "windowHours", windowHours, "observedAt", observedAt, "events", List.of());
    }
  }

  /** Read-only alert inventory. Persistence and notification are owned by the scheduled collector. */
  @GetMapping("/alerts") public Map<String,Object> alerts(@RequestParam(defaultValue="active") String status) {
    if (!Set.of("active", "all", "resolved").contains(status)) throw bad("告警状态无效");
    Map<String,Object> snapshot=runtimeHealth();
    List<AlertCandidate> active=alertCandidates(snapshot);
    try {
      String where=switch(status){case "all" -> ""; case "resolved" -> " where status='resolved'"; default -> " where status in ('open','acknowledged')";};
      List<Map<String,Object>> rows=jdbc.queryForList("""
        select id,dedupe_key,code,severity,title,detail,status,occurrence_count,first_seen_at,last_seen_at,
               acknowledged_at,acknowledged_by,resolved_at,resolved_by,metadata::text as metadata
        from operations_alerts""" + where + " order by case severity when 'critical' then 0 when 'warning' then 1 else 2 end,last_seen_at desc,id");
      return Map.of("checkedAt",snapshot.getOrDefault("checkedAt",OffsetDateTime.now(ZONE)),"activeCount",active.size(),"alerts",rows);
    } catch (DataAccessException e) {
      return Map.of("checkedAt",snapshot.getOrDefault("checkedAt",OffsetDateTime.now(ZONE)),"activeCount",active.size(),"alerts",List.of(),"error","告警存储暂不可用");
    }
  }

  @PostMapping("/alerts/{id}/acknowledge") @Transactional public Map<String,Object> acknowledgeAlert(
      @PathVariable String id, @RequestAttribute(name="dreamspace.admin.employeeNo",required=false) String employeeNo) {
    UUID alertId=parseUuid(id,"告警 ID");
    int changed=jdbc.update("update operations_alerts set status='acknowledged',acknowledged_at=now(),acknowledged_by=?,updated_at=now() where id=? and status='open'", actor(employeeNo),alertId);
    if(changed==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"告警不存在或已处理");
    return alertById(alertId);
  }

  @PostMapping("/alerts/{id}/resolve") @Transactional public Map<String,Object> resolveAlert(
      @PathVariable String id, @RequestAttribute(name="dreamspace.admin.employeeNo",required=false) String employeeNo) {
    UUID alertId=parseUuid(id,"告警 ID");
    int changed=jdbc.update("update operations_alerts set status='resolved',resolved_at=now(),resolved_by=?,updated_at=now() where id=? and status<>'resolved'", actor(employeeNo),alertId);
    if(changed==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"告警不存在或已关闭");
    return alertById(alertId);
  }

  private Map<String,Object> alertById(UUID id){
    List<Map<String,Object>> rows=jdbc.queryForList("select id,dedupe_key,code,severity,title,detail,status,occurrence_count,first_seen_at,last_seen_at,acknowledged_at,acknowledged_by,resolved_at,resolved_by,metadata::text as metadata from operations_alerts where id=?",id);
    if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"告警不存在");
    return rows.get(0);
  }
  private static String actor(String employeeNo){return employeeNo==null||employeeNo.isBlank()?"admin":employeeNo;}

  private List<AlertCandidate> alertCandidates(Map<String,Object> snapshot){
    List<AlertCandidate> out=new ArrayList<>();
    Map<?,?> queue=asMap(snapshot.get("queue"));
    addCountAlert(out,"queue.stale_running","stale_running","critical","发现长期未更新的处理中任务","有"+longValue(queue.get("staleRunning"))+"笔 running 任务超过租约时间未更新。",queue.get("staleRunning"),"staleRunning");
    addCountAlert(out,"queue.reconciliation_required","reconciliation_required","critical","存在待核对任务","有"+longValue(queue.get("reconciliationRequired"))+"笔任务正在核对，逾期或历史任务请在内容与生成中查看原因。",queue.get("reconciliationRequired"),"reconciliationRequired");
    Map<?,?> outbox=asMap(snapshot.get("outbox"));
    addCountAlert(out,"outbox.failed","outbox_failed","critical","Outbox 投递失败","有"+longValue(outbox.get("failed"))+"笔 Outbox 事件投递失败。",outbox.get("failed"),"failed");
    addCountAlert(out,"outbox.pending","outbox_pending","warning","Outbox 仍有待发布事件","有"+longValue(outbox.get("unpublished"))+"笔 Outbox 事件尚未发布。",outbox.get("unpublished"),"unpublished");
    Map<?,?> inbox=asMap(snapshot.get("inbox"));
    addCountAlert(out,"inbox.failed","inbox_failed","critical","Inbox 处理失败","有"+longValue(inbox.get("failed"))+"笔 Inbox 事件处理失败。",inbox.get("failed"),"failed");
    addCountAlert(out,"inbox.pending","inbox_pending","warning","Inbox 仍有待处理事件","有"+longValue(inbox.get("pending"))+"笔 Inbox 事件尚未处理。",inbox.get("pending"),"pending");
    Object failures=snapshot.get("recentFailures24h");
    addCountAlert(out,"generation.recent_failures","recent_generation_failures","warning","近 24 小时生成失败","近 24 小时有"+longValue(failures)+"笔任务失败或部分成功，请核对上游和落库记录。",failures,"recentFailures24h");
    Map<?,?> consistency=asMap(snapshot.get("generationConsistency"));
    addCountAlert(out,"generation.result_consistency","generation_result_consistency","critical","生图结果链路数量不一致",
        "近 24 小时发现"+longValue(consistency.get("recentMismatchCount"))+"项上游返回、资产、审核扣点或任务 attempt 记录不一致，请优先核对任务详情。",
        consistency.get("recentMismatchCount"),"recentMismatchCount");
    for(Object raw: listValue(snapshot.get("dependencies"))){
      Map<?,?> dep=asMap(raw); String depName=String.valueOf(mapValue(dep,"name","dependency")); String depStatus=String.valueOf(mapValue(dep,"status","unknown"));
      if(!"healthy".equals(depStatus)) out.add(new AlertCandidate("dependency."+depName,"dependency_unhealthy","critical","依赖不可用："+depName,String.valueOf(mapValue(dep,"message",depStatus))));
    }
    for(Object raw: listValue(snapshot.get("endpoints"))){
      Map<?,?> endpoint=asMap(raw); String model=String.valueOf(mapValue(endpoint,"model_code","model")); String role=String.valueOf(mapValue(endpoint,"role","node")); String health=String.valueOf(mapValue(endpoint,"health_status","unknown")); boolean enabled=Boolean.TRUE.equals(endpoint.get("enabled"));
      // Disabled nodes are configuration inventory, not runtime incidents. Only an
      // enabled endpoint can block generation and therefore deserves an alert.
      if(endpointNeedsAttention(endpoint)) out.add(new AlertCandidate("endpoint."+model+"."+role,"endpoint_unhealthy", "unhealthy".equals(health)?"critical":"warning", "模型节点异常："+model+" / "+role, "节点状态："+health+"。"));
    }
    return out;
  }
  static boolean endpointNeedsAttention(Map<?,?> endpoint){
    return Boolean.TRUE.equals(endpoint.get("enabled")) && !"healthy".equals(String.valueOf(mapValue(endpoint,"health_status","unknown")));
  }

  private static void addCountAlert(List<AlertCandidate> out,String key,String code,String severity,String title,String detail,Object value,String ignored){if(longValue(value)>0) out.add(new AlertCandidate(key,code,severity,title,detail));}
  private boolean notificationSchemaAvailable(){
    if(notificationSchemaAvailable!=null) return notificationSchemaAvailable;
    try {
      Boolean present=jdbc.queryForObject("""
        select exists(
          select 1 from information_schema.columns
          where table_schema=current_schema() and table_name='operations_alerts' and column_name='notification_epoch'
        ) and exists(
          select 1 from information_schema.tables
          where table_schema=current_schema() and table_name='operations_alert_deliveries'
        )
        """,Boolean.class);
      notificationSchemaAvailable=Boolean.TRUE.equals(present);
    } catch (RuntimeException ignored) {
      notificationSchemaAvailable=false;
    }
    return notificationSchemaAvailable;
  }
  private void synchronizeAlerts(List<AlertCandidate> active){
    Set<String> keys=new LinkedHashSet<>();
    boolean notificationsReady=notificationSchemaAvailable();
    String upsert=notificationsReady?"""
      insert into operations_alerts(dedupe_key,code,severity,title,detail,status,occurrence_count,first_seen_at,last_seen_at,metadata,created_at,updated_at)
      values(?,?,?,?,?,'open',1,now(),now(),'{}'::jsonb,now(),now())
      on conflict(dedupe_key) do update set code=excluded.code,severity=excluded.severity,title=excluded.title,detail=excluded.detail,
        status=case when operations_alerts.status='resolved' then 'open' else operations_alerts.status end,
        notification_epoch=case when operations_alerts.status='resolved' then operations_alerts.notification_epoch+1 else operations_alerts.notification_epoch end,
        occurrence_count=operations_alerts.occurrence_count+1,last_seen_at=now(),resolved_at=null,resolved_by=null,updated_at=now()
      """:"""
      insert into operations_alerts(dedupe_key,code,severity,title,detail,status,occurrence_count,first_seen_at,last_seen_at,metadata,created_at,updated_at)
      values(?,?,?,?,?,'open',1,now(),now(),'{}'::jsonb,now(),now())
      on conflict(dedupe_key) do update set code=excluded.code,severity=excluded.severity,title=excluded.title,detail=excluded.detail,
        status=case when operations_alerts.status='resolved' then 'open' else operations_alerts.status end,
        occurrence_count=operations_alerts.occurrence_count+1,last_seen_at=now(),resolved_at=null,resolved_by=null,updated_at=now()
      """;
    for(AlertCandidate a:active){
      keys.add(a.key());
      jdbc.update(upsert,a.key(),a.code(),a.severity(),a.title(),a.detail());
      if(notificationsReady){
        try {
          if (alertNotificationService != null) alertNotificationService.enqueue(a.key());
        } catch (RuntimeException ignored) {
          // Notification delivery must never block alert persistence or the scheduler.
        }
      }
    }
    if(keys.isEmpty()) jdbc.update("update operations_alerts set status='resolved',resolved_at=coalesce(resolved_at,now()),updated_at=now() where status in ('open','acknowledged')");
    else {String placeholders=String.join(",",Collections.nCopies(keys.size(),"?")); jdbc.update("update operations_alerts set status='resolved',resolved_at=coalesce(resolved_at,now()),updated_at=now() where status in ('open','acknowledged') and dedupe_key not in ("+placeholders+")",keys.toArray());}
  }
  private static Map<?,?> asMap(Object value){return value instanceof Map<?,?> map?map:Map.of();}
  private static Object mapValue(Map<?,?> map,String key,Object fallback){Object value=map.get(key); return value==null?fallback:value;}
  private static List<?> listValue(Object value){return value instanceof List<?> list?list:List.of();}
  private static long longValue(Object value){return value instanceof Number n?n.longValue():0L;}
  private record AlertCandidate(String key,String code,String severity,String title,String detail){}

  private Map<String,Object> probeRedis(){
    if(redis==null) return Map.of("name","redis","status","unknown","message","运行于测试或未配置 Redis 客户端");
    if (redis.getConnectionFactory()==null) return Map.of("name","redis","status","critical","message","Redis 依赖不可用");
    try (var connection=redis.getConnectionFactory().getConnection()) {
      String pong=connection.ping();
      return Map.of("name","redis","status","PONG".equalsIgnoreCase(pong)?"healthy":"warning");
    } catch (Exception e) { return Map.of("name","redis","status","critical","message","Redis 依赖不可用"); }
  }
  private Map<String,Object> runtimeUnavailable(Map<String,Object> redisHealth){
    Map<String,Object> result=new LinkedHashMap<>(); result.put("status","critical"); result.put("dataStatus","unavailable"); result.put("checkedAt",OffsetDateTime.now(ZONE));
    Map<String,Object> queue=new LinkedHashMap<>(); queue.put("queued",null); queue.put("running",null); queue.put("reconciliationRequired",null); queue.put("staleRunning",null);
    Map<String,Object> outbox=new LinkedHashMap<>(); outbox.put("unpublished",null); outbox.put("failed",null);
    Map<String,Object> inbox=new LinkedHashMap<>(); inbox.put("pending",null); inbox.put("failed",null);
    result.put("queue",queue); result.put("outbox",outbox); result.put("inbox",inbox); result.put("recentFailures24h",null); result.put("failuresByNode24h",List.of());
    result.put("generationConsistency",Map.of("windowHours",24,"status","unavailable")); result.put("endpoints",List.of());
    Map<String,Object> storage=storageDiagnostics.snapshot(false);
    result.put("storage",storage);
    result.put("dependencies",List.of(Map.of("name","database","status","critical","message","数据库依赖不可用"),redisHealth,
        Map.of("name","object-storage","status",storage.get("status"),"message",storage.get("message"))));
    return result;
  }
  private String overallStatus(long queued,long running,long reconciliation,long stale,long outbox,long failedOutbox,long inbox,long failedInbox,long recentFailures,Map<String,Object> consistency,List<Map<String,Object>> endpoints,Map<String,Object> redisHealth,Map<String,Object> storage){
    boolean critical=reconciliation>0||stale>0||failedOutbox>0||failedInbox>0||longValue(consistency.get("recentMismatchCount"))>0||"critical".equals(redisHealth.get("status"))||"critical".equals(storage.get("status"));
    boolean warning=queued>0||outbox>0||inbox>0||recentFailures>0||endpoints.stream().anyMatch(OperationsAdminController::endpointNeedsAttention)||!"healthy".equals(redisHealth.get("status"))||!"healthy".equals(storage.get("status"));
    return critical?"critical":warning?"warning":"healthy";
  }
  private long count(String sql,Object... args){Long value=jdbc.queryForObject(sql,Long.class,args); return value==null?0L:value;}
  private OffsetDateTime timestamp(String sql,Object... args){return jdbc.query(sql,args,rs -> {if(!rs.next()) return null; java.time.OffsetDateTime value=rs.getObject(1,java.time.OffsetDateTime.class); return value;});}

  /** Read-only evidence view used to explain a summary mismatch without changing any ledger rows. */
  Map<String,Object> reconciliationDetails(String date, String userId, String taskId) {
    return reconciliationDetails(false, date, userId, taskId);
  }

  @GetMapping("/reconciliation/details") public Map<String,Object> reconciliationDetails(
      @RequestAttribute(name="dreamspace.admin.generationRead",required=false) Boolean generationRead,
      @RequestParam(required=false) String date,
      @RequestParam(required=false) String userId,
      @RequestParam(required=false) String taskId) {
    LocalDate day=parseDate(date);
    UUID user=parseUuid(userId,"用户 ID");
    UUID task=parseUuid(taskId,"任务 ID");
    OffsetDateTime start=day.atStartOfDay(ZONE).toOffsetDateTime(), end=day.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();

    QueryFilter transactionFilter=new QueryFilter("ct.created_at>=? and ct.created_at<?", new ArrayList<>(List.of(start,end)));
    transactionFilter.addUuid("ct.user_id", user);
    transactionFilter.addUuid("ct.task_id", task);
    List<Map<String,Object>> transactions=jdbc.queryForList("""
      select ct.id,ct.user_id,u.email,u.nickname,ct.task_id,ct.type,ct.points,ct.idempotency_key,ct.note,ct.created_by,ct.created_at,
        case when ct.type='adjustment' then false
             when ct.type in ('daily_checkin','invite_reward') then reward.transaction_id is not null
             when ct.type='recharge' then exists(select 1 from credit_grants cg where cg.source_transaction_id=ct.id)
             when ct.type='refund' then false
             when ct.type='refund_hold' then exists(select 1 from payment_refunds pr where pr.hold_transaction_id=ct.id and pr.user_id=ct.user_id and pr.refund_points=ct.points)
             when ct.type='refund_release' then exists(select 1 from payment_refunds pr where pr.settlement_transaction_id=ct.id and pr.user_id=ct.user_id and pr.refund_points=ct.points and pr.status in ('rejected','failed'))
             when ct.type='payment_refund' then exists(select 1 from payment_refunds pr join credit_grants cg on cg.id=pr.grant_id where pr.settlement_transaction_id=ct.id and pr.user_id=ct.user_id and pr.refund_points=ct.points and pr.status='refunded' and cg.refunded_points=ct.points)
             else true end as reconciled,
        case when ct.type='adjustment' then 'adjustment requires manual business evidence'
             when ct.type='refund' then 'legacy refund movement requires manual evidence'
             when ct.type in ('daily_checkin','invite_reward') and reward.transaction_id is null then 'no matching reward and grant'
             when ct.type='recharge' and not exists(select 1 from credit_grants cg where cg.source_transaction_id=ct.id) then 'no matching credit grant'
             when ct.type='refund_hold' and not exists(select 1 from payment_refunds pr where pr.hold_transaction_id=ct.id and pr.user_id=ct.user_id and pr.refund_points=ct.points) then 'no matching refund hold'
             when ct.type in ('refund_release','payment_refund') and not exists(select 1 from payment_refunds pr where pr.settlement_transaction_id=ct.id and pr.user_id=ct.user_id and pr.refund_points=ct.points and ((ct.type='refund_release' and pr.status in ('rejected','failed')) or (ct.type='payment_refund' and pr.status='refunded'))) then 'no matching refund settlement'
             else null end as unreconciled_reason
      from credit_transactions ct join users u on u.id=ct.user_id
      left join (select r.transaction_id,r.kind,r.user_id,r.points from credit_rewards r
                 join credit_grants g on g.id=r.grant_id and g.source='reward'
                   and g.source_transaction_id=r.transaction_id and g.user_id=r.user_id and g.granted_points=r.points)
        reward on reward.transaction_id=ct.id and reward.kind=ct.type and reward.user_id=ct.user_id and reward.points=ct.points
      where """ + " " + transactionFilter.sql() + " order by ct.created_at desc,ct.id", transactionFilter.args().toArray());

    QueryFilter grantFilter=new QueryFilter("cg.created_at>=? and cg.created_at<?", new ArrayList<>(List.of(start,end)));
    grantFilter.addUuid("cg.user_id", user);
    List<Map<String,Object>> grants=jdbc.queryForList("""
      select cg.id,cg.user_id,u.email,u.nickname,cg.source,cg.granted_points,cg.consumed_points,cg.refund_held_points,cg.refunded_points,cg.source_transaction_id,cg.created_at
      from credit_grants cg join users u on u.id=cg.user_id
      where """ + " " + grantFilter.sql() + " order by cg.created_at desc,cg.id", grantFilter.args().toArray());

    QueryFilter taskFilter=new QueryFilter("gt.created_at>=? and gt.created_at<?", new ArrayList<>(List.of(start,end)));
    taskFilter.addUuid("gt.user_id", user);
    taskFilter.addUuid("gt.id", task);
    List<Map<String,Object>> tasks=jdbc.queryForList("""
      select %sgt.id task_id,gt.user_id,u.email,u.nickname,gt.status,gt.image_count,gt.reserved_points,gt.charged_points,
        (select coalesce(sum(c.points),0) from credit_transactions c where c.task_id=gt.id and c.type='release') released_points,
        (select count(*) from generation_assets ga where ga.task_id=gt.id) actual_asset_count,gt.created_at
      from generation_tasks gt join users u on u.id=gt.user_id
      where """.formatted(TaskSpecProjection.columns(generationRead)) + " " + taskFilter.sql() + " order by gt.created_at desc,gt.id", taskFilter.args().toArray());

    List<Map<String,Object>> unreconciled=transactions.stream().filter(row -> Boolean.FALSE.equals(row.get("reconciled"))).toList();
    List<Map<String,Object>> differences=balanceDifferences(start,end,user,task);
    Map<String,Object> result=new LinkedHashMap<>();
    result.put("date",day.toString()); result.put("from",start); result.put("to",end);
    result.put("filters",Map.of("userId",userId==null?"":userId,"taskId",taskId==null?"":taskId));
    result.put("transactions",transactions); result.put("grants",grants); result.put("tasks",tasks);
    result.put("unreconciledMovements",unreconciled); result.put("balanceDifferences",differences);
    return result;
  }

  private List<Map<String,Object>> balanceDifferences(OffsetDateTime start,OffsetDateTime end,UUID user,UUID task){
    StringBuilder sql=new StringBuilder("""
      select u.id user_id,u.email,u.nickname,coalesce(ca.available_points,0) actual_available_points,
        coalesce(ca.frozen_points,0) actual_frozen_points,coalesce(ca.refund_held_points,0) actual_refund_held_points,
        coalesce((select sum(cg.granted_points) from credit_grants cg where cg.user_id=u.id),0) total_granted_points,
        coalesce((select sum(ct.points) from credit_transactions ct where ct.user_id=u.id and ct.type='charge'),0) total_charged_points,
        coalesce((select sum(ct.points) from credit_transactions ct where ct.user_id=u.id and ct.type='payment_refund'),0) total_refunded_points,
        coalesce(ca.available_points,0)+coalesce(ca.frozen_points,0)+coalesce(ca.refund_held_points,0) actual_points,
        coalesce((select sum(cg.granted_points) from credit_grants cg where cg.user_id=u.id),0)-
          coalesce((select sum(ct.points) from credit_transactions ct where ct.user_id=u.id and ct.type='charge'),0)-
          coalesce((select sum(ct.points) from credit_transactions ct where ct.user_id=u.id and ct.type='payment_refund'),0) expected_points
      from users u left join credit_accounts ca on ca.user_id=u.id
      where exists (select 1 from credit_transactions tx where tx.user_id=u.id and tx.created_at>=? and tx.created_at<?)
         or exists (select 1 from generation_tasks tg where tg.user_id=u.id and tg.created_at>=? and tg.created_at<?)
      """);
    List<Object> args=new ArrayList<>(List.of(start,end,start,end));
    if(user!=null){sql.append(" and u.id=?");args.add(user);}
    if(task!=null){sql.append(" and exists (select 1 from generation_tasks ttask where ttask.user_id=u.id and ttask.id=? )");args.add(task);}
    sql.append(" order by u.email");
    return jdbc.queryForList(sql.toString(),args.toArray()).stream().map(row -> {
      Map<String,Object> out=new LinkedHashMap<>(row);
      long actual=((Number)row.getOrDefault("actual_points",0)).longValue();
      long expected=((Number)row.getOrDefault("expected_points",0)).longValue();
      out.put("difference",actual-expected); out.put("balanced",actual==expected); return out;
    }).toList();
  }

  private static LocalDate parseDate(String value){
    if(value==null||value.isBlank()) return LocalDate.now(ZONE);
    try{return LocalDate.parse(value);}
    catch(DateTimeParseException e){throw bad("日期格式必须为 YYYY-MM-DD");}
  }
  private static UUID parseUuid(String value,String label){
    if(value==null||value.isBlank()) return null;
    try{return UUID.fromString(value);}catch(IllegalArgumentException e){throw bad(label+"格式无效");}
  }
  private long number(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
  private static long numberValue(Object value){return value instanceof Number n ? n.longValue() : 0L;}
  private static ResponseStatusException bad(String m){return new ResponseStatusException(HttpStatus.BAD_REQUEST,m);}
  public record PricingRequest(int standard2k,int standard4k,Integer promo2k,Integer promo4k,OffsetDateTime promoStartsAt,OffsetDateTime promoEndsAt){}

  private static final class QueryFilter {
    private final StringBuilder sql=new StringBuilder(); private final List<Object> args;
    QueryFilter(String initial,List<Object> args){sql.append(initial);this.args=args;}
    void addUuid(String column,UUID value){if(value!=null){sql.append(" and ").append(column).append("=?");args.add(value);}}
    String sql(){return sql.toString();} List<Object> args(){return args;}
  }
}
