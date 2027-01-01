package com.dreamspace.worker;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL advisory-lock concurrency test in a disposable schema. */
@EnabledIfEnvironmentVariable(named = "DS_POSTGRES_TEST", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GenerationConcurrencyGatePostgresTest {
  private JdbcTemplate root;
  private JdbcTemplate jdbc;
  private TransactionTemplate tx;
  private String schema;
  private UUID user;
  private UUID endpoint;

  @BeforeAll void createIsolatedSchema() {
    String url = System.getenv().getOrDefault("DS_TEST_DATABASE_URL", "jdbc:postgresql://127.0.0.1:5432/dreamspace_dev");
    String dbUser = System.getenv().getOrDefault("DS_TEST_DATABASE_USER", "wing");
    String password = System.getenv().getOrDefault("DS_TEST_DATABASE_PASSWORD", "");
    root = new JdbcTemplate(new DriverManagerDataSource(url, dbUser, password));
    schema = "ds_concurrency_test_" + UUID.randomUUID().toString().replace("-", "");
    root.execute("create schema " + schema);
    jdbc = new JdbcTemplate(new DriverManagerDataSource(
        url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema, dbUser, password));
    jdbc.execute("create table generation_tasks(id uuid primary key, user_id uuid not null, status varchar(32) not null, claim_token uuid, claimed_at timestamptz)");
    jdbc.execute("create table task_attempts(task_id uuid not null, attempt_no integer not null, model_endpoint_id uuid, lifecycle_state varchar(32) not null)");
    tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    user = UUID.randomUUID();
    endpoint = UUID.randomUUID();
  }

  @BeforeEach void clearIsolatedTables() {
    jdbc.execute("truncate table task_attempts, generation_tasks");
  }

  @AfterAll void dropIsolatedSchema() {
    if (root != null && schema != null && schema.matches("ds_concurrency_test_[0-9a-f]{32}")) {
      root.execute("drop schema " + schema + " cascade");
    }
  }

  @Test void onlyTheCurrentLiveWorkerCanRenewAndNeverResurrectAStaleClaim() {
    var gate=new GenerationConcurrencyGate(jdbc,2,2,1);
    UUID task=UUID.randomUUID(), owner=UUID.randomUUID(), next=UUID.randomUUID();
    jdbc.update("insert into generation_tasks values(?,?,'running',?,now()-interval '12 minutes')",task,user,owner);
    assertFalse(gate.renewClaim(task,next));
    assertTrue(gate.renewClaim(task,owner));
    assertTrue(jdbc.queryForObject("select claimed_at>now()-interval '1 minute' from generation_tasks where id=?",Boolean.class,task));
    jdbc.update("update generation_tasks set claim_token=? where id=?",next,task);
    assertFalse(gate.renewClaim(task,owner));
    jdbc.update("update generation_tasks set claimed_at=now()-interval '16 minutes' where id=?",task);
    assertFalse(gate.renewClaim(task,next));
    jdbc.update("update generation_tasks set status='reviewing',claimed_at=now() where id=?",task);
    assertFalse(gate.renewClaim(task,next));
  }

  @Test void concurrentWorkersCannotExceedPlatformLimit() throws Exception {
    GenerationConcurrencyGate gateA = new GenerationConcurrencyGate(jdbc, 2, 2, 1);
    GenerationConcurrencyGate gateB = new GenerationConcurrencyGate(jdbc, 2, 2, 1);
    CountDownLatch admitted = new CountDownLatch(1);
    CountDownLatch secondAttempting = new CountDownLatch(1);
    CountDownLatch commit = new CountDownLatch(1);
    UUID firstTask = UUID.randomUUID();
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> tx.execute(status -> {
        assertTrue(gateA.tryAdmitTask(user, endpoint));
        jdbc.update("insert into generation_tasks(id,user_id,status) values(?,?,?)", firstTask, user, "running");
        jdbc.update("insert into task_attempts values(?,?,?,?)", firstTask, 1, endpoint, "started");
        admitted.countDown();
        await(commit);
        return null;
      }));
      if (!admitted.await(3, TimeUnit.SECONDS)) {
        first.get(1, TimeUnit.SECONDS); // Surface the worker exception instead of hiding it behind a latch timeout.
        fail("first worker did not reach the admission barrier");
      }
      var second = pool.submit(() -> {
        secondAttempting.countDown();
        return tx.execute(status -> gateB.tryAdmitTask(UUID.randomUUID(), UUID.randomUUID()));
      });
      assertTrue(secondAttempting.await(3, TimeUnit.SECONDS));
      awaitAdvisoryLockWaiter();
      commit.countDown();
      first.get(3, TimeUnit.SECONDS);
      assertFalse(second.get(3, TimeUnit.SECONDS), "the second worker must observe the committed platform slot");
      assertEquals(1, jdbc.queryForObject("select count(*) from generation_tasks where status='running'", Integer.class));
    } finally {
      commit.countDown();
      pool.shutdownNow();
    }
  }

  @Test void concurrentConsumersCannotClaimTheSameQueuedTask() throws Exception {
    UUID taskId = UUID.randomUUID();
    UUID firstClaim = UUID.randomUUID();
    UUID secondClaim = UUID.randomUUID();
    jdbc.update("insert into generation_tasks(id,user_id,status) values(?,?,?)", taskId, user, "queued");
    CountDownLatch firstHasRowLock = new CountDownLatch(1);
    CountDownLatch secondIsClaiming = new CountDownLatch(1);
    CountDownLatch allowFirstCommit = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> tx.execute(status -> {
        String taskStatus = jdbc.queryForObject("select status from generation_tasks where id=? for update", String.class, taskId);
        if (!"queued".equals(taskStatus)) return false;
        jdbc.update("update generation_tasks set status='running',claim_token=? where id=? and status='queued'", firstClaim, taskId);
        firstHasRowLock.countDown();
        await(allowFirstCommit);
        return true;
      }));
      assertTrue(firstHasRowLock.await(3, TimeUnit.SECONDS), "first consumer should lock and claim the queued task");

      var second = pool.submit(() -> {
        secondIsClaiming.countDown();
        return tx.execute(status -> {
          String taskStatus = jdbc.queryForObject("select status from generation_tasks where id=? for update", String.class, taskId);
          if (!"queued".equals(taskStatus)) return false;
          jdbc.update("update generation_tasks set status='running',claim_token=? where id=? and status='queued'", secondClaim, taskId);
          return true;
        });
      });
      assertTrue(secondIsClaiming.await(3, TimeUnit.SECONDS));
      awaitRowLockWaiter();
      allowFirstCommit.countDown();

      assertTrue(first.get(3, TimeUnit.SECONDS));
      assertFalse(second.get(3, TimeUnit.SECONDS), "second consumer must observe the first committed claim");
      assertEquals("running", jdbc.queryForObject("select status from generation_tasks where id=?", String.class, taskId));
      assertEquals(firstClaim, jdbc.queryForObject("select claim_token from generation_tasks where id=?", UUID.class, taskId));
      assertEquals(1, jdbc.queryForObject("select count(*) from generation_tasks where id=? and status='running'", Integer.class, taskId));
    } finally {
      allowFirstCommit.countDown();
      pool.shutdownNow();
    }
  }

  @Test void perUserAndEndpointLimitsAreCheckedAgainstActiveClaims() {
    GenerationConcurrencyGate gate = new GenerationConcurrencyGate(jdbc, 1, 1, 10);
    UUID task = UUID.randomUUID();
    jdbc.update("insert into generation_tasks(id,user_id,status) values(?,?,?)", task, user, "running");
    jdbc.update("insert into task_attempts values(?,?,?,?)", task, 1, endpoint, "started");
    boolean sameUserAdmitted = Boolean.TRUE.equals(tx.execute(status -> gate.tryAdmitTask(user, UUID.randomUUID())));
    boolean sameEndpointAdmitted = Boolean.TRUE.equals(tx.execute(status -> gate.tryAdmitEndpoint(endpoint)));
    boolean otherUserAdmitted = Boolean.TRUE.equals(tx.execute(status -> gate.tryAdmitTask(UUID.randomUUID(), UUID.randomUUID())));
    assertFalse(sameUserAdmitted, "same user is at capacity");
    assertFalse(sameEndpointAdmitted, "endpoint is at capacity");
    assertTrue(otherUserAdmitted, "another user and endpoint can proceed");
    jdbc.update("update task_attempts set lifecycle_state='response_received' where task_id=?", task);
    boolean endpointAdmittedAfterCompletion = Boolean.TRUE.equals(tx.execute(status -> gate.tryAdmitEndpoint(endpoint)));
    assertTrue(endpointAdmittedAfterCompletion, "a completed provider attempt frees its node slot");
  }

  private void awaitRowLockWaiter() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (System.nanoTime() < deadline) {
      Integer waiters = root.queryForObject("""
          select count(*) from pg_stat_activity
          where wait_event_type='Lock'
            and query like 'select status from generation_tasks where id=%for update%'
          """, Integer.class);
      if (waiters != null && waiters > 0) return;
      Thread.sleep(10);
    }
    fail("second consumer never waited on the task row lock");
  }

  private void awaitAdvisoryLockWaiter() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (System.nanoTime() < deadline) {
      Integer waiters = jdbc.queryForObject(
          "select count(*) from pg_locks where locktype='advisory' and not granted", Integer.class);
      if (waiters != null && waiters > 0) return;
      Thread.sleep(10);
    }
    fail("second worker never blocked on an advisory lock");
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(3, TimeUnit.SECONDS)) throw new AssertionError("timed out waiting to release transaction");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }
}
