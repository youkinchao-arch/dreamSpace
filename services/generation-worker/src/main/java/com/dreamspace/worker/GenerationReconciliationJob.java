package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationReconciliationService;
import com.dreamspace.shared.storage.ObjectStorage;
import jakarta.annotation.PreDestroy;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Keep slow storage checks off the generation consumer and heartbeat scheduler. */
@Component
public final class GenerationReconciliationJob {
  private static final Logger log = LoggerFactory.getLogger(GenerationReconciliationJob.class);
  private final GenerationReconciliationService service;
  private final Semaphore slots = new Semaphore(2);
  private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

  public GenerationReconciliationJob(JdbcTemplate jdbc, ObjectStorage storage) {
    service = new GenerationReconciliationService(jdbc, storage);
  }

  @Scheduled(fixedDelay = 2000)
  public void poll() {
    int capacity = slots.availablePermits();
    if (capacity == 0 || pool.isShutdown()) return;
    for (UUID task : service.claim(capacity)) {
      if (!slots.tryAcquire()) break;
      pool.execute(() -> {
        try {
          var result = service.automatic(task);
          log.info("Generation reconciliation {}: {}", task, result);
        } catch (GenerationReconciliationService.Blocked blocked) {
          log.warn("Generation reconciliation {} deferred ({})", task, blocked.kind());
        } catch (RuntimeException failed) {
          log.error("Generation reconciliation {} will retry ({})", task, failed.getClass().getSimpleName());
        } finally {
          slots.release();
        }
      });
    }
  }

  @PreDestroy
  void close() { pool.shutdownNow(); }
}
