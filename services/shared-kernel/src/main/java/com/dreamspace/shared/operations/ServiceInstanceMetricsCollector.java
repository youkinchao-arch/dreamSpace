package com.dreamspace.shared.operations;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.lang.management.GarbageCollectorMXBean;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** Bounded process evidence. Monitoring failures never participate in task execution or settlement. */
@Import(OperationsMetricsConfiguration.class)
public class ServiceInstanceMetricsCollector {
  private static final int MAX_SAMPLES = 120;
  private final String serviceName;
  private final String instanceId;
  private final Clock clock;
  private final Deque<Map<String,Object>> samples = new ArrayDeque<>();
  private volatile JdbcTemplate jdbc;
  private volatile boolean enabled = true;
  private volatile String persistence = "not_configured";

  @Autowired
  public ServiceInstanceMetricsCollector(@Value("${spring.application.name:service}") String serviceName) {
    this(serviceName, Clock.systemUTC());
  }

  ServiceInstanceMetricsCollector(String serviceName, Clock clock) {
    this.serviceName = serviceName;
    this.clock = clock;
    this.instanceId = serviceName + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0,8);
  }

  @Autowired(required = false)
  public void setJdbcTemplate(JdbcTemplate jdbc) {
    // A separate template sets a statement timeout without changing the business template.
    if (jdbc.getDataSource() != null) {
      JdbcTemplate metricsJdbc = new JdbcTemplate(jdbc.getDataSource());
      metricsJdbc.setQueryTimeout(2);
      this.jdbc = metricsJdbc;
    } else {
      this.jdbc = jdbc;
    }
    persistence = "empty";
  }

  @Value("${dream-space.operations.instance-sample-enabled:true}")
  public void setEnabled(boolean enabled) { this.enabled = enabled; }

  @Scheduled(scheduler = "operationsMetricsScheduler",
      fixedDelayString = "${dream-space.operations.instance-sample-ms:60000}",
      initialDelayString = "${dream-space.operations.instance-initial-delay-ms:1000}")
  public void sampleScheduled() { sample(); }

  public void sample() {
    if (!enabled) return;
    Map<String,Object> value = collect();
    synchronized (samples) {
      samples.addLast(Collections.unmodifiableMap(value));
      while (samples.size() > MAX_SAMPLES) samples.removeFirst();
    }
    // No network or database work holds the snapshot lock.
    JdbcTemplate storage = jdbc;
    if (storage == null) return;
    try {
      storage.update("""
        insert into operations_instance_metric_samples
          (instance_id,observed_at,uptime_ms,heap_used_bytes,heap_committed_bytes,heap_max_bytes,
           non_heap_used_bytes,non_heap_committed_bytes,thread_count,daemon_thread_count,
           gc_collection_count,gc_collection_time_ms,loaded_class_count,process_cpu_load,system_cpu_load)
        values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict (instance_id,observed_at) do nothing
        """, instanceId, value.get("observedAt"), value.get("uptimeMs"), value.get("heapUsedBytes"),
          value.get("heapCommittedBytes"), value.get("heapMaxBytes"), value.get("nonHeapUsedBytes"),
          value.get("nonHeapCommittedBytes"), value.get("threadCount"), value.get("daemonThreadCount"),
          value.get("gcCollectionCount"), value.get("gcCollectionTimeMs"), value.get("loadedClassCount"),
          value.get("processCpuLoad"), value.get("systemCpuLoad"));
      persistence = "available";
    } catch (DataAccessException unavailableStorage) {
      persistence = "unavailable";
    }
  }

  /** A pure read: page refreshes cannot generate samples or write to the optional table. */
  public Map<String,Object> snapshot() {
    Map<String,Object> result = new LinkedHashMap<>();
    synchronized (samples) {
      Map<String,Object> latest = samples.peekLast();
      result.put("service", serviceName);
      result.put("instanceId", instanceId);
      result.put("instance", latest);
      result.put("history", new ArrayList<>(samples));
      result.put("sampleCount", samples.size());
      result.put("retentionSamples", MAX_SAMPLES);
      long age = latest == null ? -1 : Math.max(0, Duration.between(((OffsetDateTime) latest.get("observedAt")).toInstant(), clock.instant()).getSeconds());
      result.put("ageSeconds", age < 0 ? null : age);
      result.put("status", !enabled ? "disabled" : latest == null ? "empty" : age > 180 ? "stale" : "available");
    }
    result.put("persistence", persistence);
    return result;
  }

  private Map<String,Object> collect() {
    Runtime runtime = Runtime.getRuntime();
    MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
    MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
    var threads = ManagementFactory.getThreadMXBean();
    long gcCount = 0, gcTimeMs = 0;
    for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
      if (gc.getCollectionCount() >= 0) gcCount += gc.getCollectionCount();
      if (gc.getCollectionTime() >= 0) gcTimeMs += gc.getCollectionTime();
    }
    Map<String,Object> value = new LinkedHashMap<>();
    value.put("service", serviceName);
    value.put("instanceId", instanceId);
    value.put("observedAt", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
    value.put("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());
    value.put("heapUsedBytes", heap.getUsed());
    value.put("heapCommittedBytes", heap.getCommitted());
    value.put("heapMaxBytes", heap.getMax() > 0 ? heap.getMax() : runtime.maxMemory());
    value.put("nonHeapUsedBytes", nonHeap.getUsed() >= 0 ? nonHeap.getUsed() : null);
    value.put("nonHeapCommittedBytes", nonHeap.getCommitted() >= 0 ? nonHeap.getCommitted() : null);
    value.put("threadCount", threads.getThreadCount());
    value.put("daemonThreadCount", threads.getDaemonThreadCount());
    value.put("gcCollectionCount", gcCount);
    value.put("gcCollectionTimeMs", gcTimeMs);
    value.put("loadedClassCount", ManagementFactory.getClassLoadingMXBean().getLoadedClassCount());
    if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
      double process = os.getProcessCpuLoad(), system = os.getCpuLoad();
      value.put("processCpuLoad", Double.isFinite(process) && process >= 0 ? process : null);
      value.put("systemCpuLoad", Double.isFinite(system) && system >= 0 ? system : null);
    } else {
      value.put("processCpuLoad", null);
      value.put("systemCpuLoad", null);
    }
    return value;
  }
}
