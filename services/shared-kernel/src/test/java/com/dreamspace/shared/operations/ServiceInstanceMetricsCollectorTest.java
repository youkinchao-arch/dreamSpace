package com.dreamspace.shared.operations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

class ServiceInstanceMetricsCollectorTest {
  @Test void jobRecorderPublishesSuccessAndFailureEvidenceWithoutChangingWorkResult() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    var recorder=new OperationsJobRunRecorder(jdbc,"generation-worker");
    recorder.run("test-job",()->{});
    verify(jdbc).update(contains("insert into operations_job_runs"), any(Object[].class));
    verify(jdbc).update(contains("update operations_job_runs"), any(Object[].class));
    var failure=new IllegalStateException("provider timeout");
    assertThrows(IllegalStateException.class,()->recorder.run("failed-job",()->{throw failure;}));
    verify(jdbc, times(2)).update(contains("insert into operations_job_runs"), any(Object[].class));
    verify(jdbc, times(2)).update(contains("update operations_job_runs"), any(Object[].class));
  }

  @Test void jobRecorderTreatsMissingOptionalTableAsBestEffort() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    when(jdbc.update(anyString(),any(Object[].class))).thenThrow(new DataAccessResourceFailureException("optional table missing"));
    assertDoesNotThrow(()->new OperationsJobRunRecorder(jdbc,"worker").run("test-job",()->{}));
  }

  @Test void optionalStorageFailureRetainsBoundedEvidenceAndSnapshotDoesNotWrite() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    when(jdbc.update(anyString(),any(Object[].class))).thenThrow(new DataAccessResourceFailureException("offline"));
    var collector=new ServiceInstanceMetricsCollector("worker");
    collector.setJdbcTemplate(jdbc);
    for(int i=0;i<125;i++) collector.sample();
    clearInvocations(jdbc);
    Map<String,Object> result=collector.snapshot();
    assertEquals(120,result.get("sampleCount"));
    assertEquals("unavailable",result.get("persistence"));
    assertEquals("available",result.get("status"));
    assertEquals("worker",((Map<?,?>)result.get("instance")).get("service"));
    assertNotNull(((Map<?,?>)result.get("instance")).get("nonHeapUsedBytes"));
    assertNotNull(((Map<?,?>)result.get("instance")).get("gcCollectionCount"));
    assertNotNull(((Map<?,?>)result.get("instance")).get("loadedClassCount"));
    verifyNoInteractions(jdbc);
  }

  @Test void emptyAndDisabledDoNotPretendToBeHealthyOrSampleOnRead() {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    var collector=new ServiceInstanceMetricsCollector("user-api");
    collector.setJdbcTemplate(jdbc);
    assertEquals("empty",collector.snapshot().get("status"));
    collector.setEnabled(false);
    collector.sampleScheduled();
    assertEquals("disabled",collector.snapshot().get("status"));
    assertNull(collector.snapshot().get("instance"));
    verify(jdbc).getDataSource();
    verifyNoMoreInteractions(jdbc);
  }

  @Test void expiredSampleIsStaleAndInstanceIdsSurvivePidReuse() {
    var now=new AtomicReference<>(Instant.parse("2026-11-24T00:00:00Z"));
    Clock clock=new Clock(){
      public ZoneId getZone(){return ZoneOffset.UTC;}
      public Clock withZone(ZoneId zone){return this;}
      public Instant instant(){return now.get();}
    };
    var collector=new ServiceInstanceMetricsCollector("admin-api",clock);
    collector.sample();
    now.set(now.get().plusSeconds(181));
    assertEquals("stale",collector.snapshot().get("status"));
    assertEquals(181L,collector.snapshot().get("ageSeconds"));
    assertNotEquals(collector.snapshot().get("instanceId"),new ServiceInstanceMetricsCollector("admin-api",clock).snapshot().get("instanceId"));
  }

  @Test void stalledPersistenceDoesNotBlockSnapshotReads() throws Exception {
    JdbcTemplate jdbc=mock(JdbcTemplate.class);
    CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
    when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(call->{entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return 1;});
    var collector=new ServiceInstanceMetricsCollector("worker");
    collector.setJdbcTemplate(jdbc);
    try(var executor=Executors.newSingleThreadExecutor()){
      Future<?> writer=executor.submit(collector::sample);
      try{
        assertTrue(entered.await(3,TimeUnit.SECONDS));
        assertTimeoutPreemptively(Duration.ofMillis(500),()->assertEquals(1,collector.snapshot().get("sampleCount")));
      }finally{release.countDown();}
      writer.get(3,TimeUnit.SECONDS);
    }
  }

  @Test void metricsAndBusinessSchedulersAreDifferentBoundedExecutors() {
    try(var context=new AnnotationConfigApplicationContext(OperationsMetricsConfiguration.class)){
      var metrics=context.getBean("operationsMetricsScheduler",ThreadPoolTaskScheduler.class);
      var business=context.getBean("taskScheduler",ThreadPoolTaskScheduler.class);
      assertNotSame(metrics,business);
      assertEquals(1,metrics.getScheduledThreadPoolExecutor().getCorePoolSize());
      assertNotEquals(metrics.getThreadNamePrefix(),business.getThreadNamePrefix());
    }
  }
}
