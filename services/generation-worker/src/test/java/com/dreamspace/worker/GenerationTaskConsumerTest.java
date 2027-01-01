package com.dreamspace.worker;

import com.dreamspace.shared.credits.GenerationSettlementService;
import com.dreamspace.shared.queue.*;
import com.dreamspace.shared.security.CredentialCipher;
import com.dreamspace.shared.storage.ObjectStorage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Isolated control-flow tests, NOT evidence of real providers, PostgreSQL or Redis integration. */
class GenerationTaskConsumerTest {
  private static final byte[] TEST_PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/pXcAAAAASUVORK5CYII=");
  private final UUID taskId = UUID.randomUUID(), eventId = UUID.randomUUID(), modelId = UUID.randomUUID();
  private final StreamPublisher streams = mock(StreamPublisher.class);
  private final ConsumerLease leases = mock(ConsumerLease.class);
  private final DurableInbox inbox = mock(DurableInbox.class);
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final ImageProvider provider = mock(ImageProvider.class);
  private final ObjectStorage storage = mock(ObjectStorage.class);
  private final GenerationSettlementService settlement = mock(GenerationSettlementService.class);
  private final TrackingTransactions transactions = new TrackingTransactions();
  private final CredentialCipher cipher = new CredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
  private final List<List<Object>> writes = new ArrayList<>();
  private GenerationTaskConsumer consumer;
  private MapRecord<String, Object, Object> record;

  @BeforeEach void setup() throws Exception {
    consumer = new GenerationTaskConsumer(streams, leases, inbox, jdbc, new ObjectMapper(), provider, storage,
        cipher, settlement, new TransactionTemplate(transactions));
    Map<Object, Object> values = Map.of("event_id", eventId.toString(), "event_type", "generation.task.queued",
        "payload", "{\"taskId\":\"" + taskId + "\"}");
    record = StreamRecords.newRecord().in("test-stream").ofMap(values).withId(RecordId.of("1-0"));
    when(inbox.begin("generation-worker", eventId)).thenReturn(true);
    when(jdbc.queryForMap(anyString(), eq(taskId))).thenReturn(Map.of("status", "queued", "prompt", "test-only",
        "aspect_ratio", "1:1", "resolution", "2K", "image_count", 2));
    when(jdbc.queryForList(anyString())).thenReturn(List.of(endpoint("primary"), endpoint("backup")));
    when(jdbc.queryForList(startsWith("select id from generation_tasks"), any(Object[].class)))
        .thenReturn(List.of(Map.of("id", taskId)));
    when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(taskId))).thenReturn(1);
    when(provider.generate(any(), any())).thenReturn(result(2));
    doAnswer(call -> {
      writes.add(Arrays.asList(call.getArguments()));
      return 1;
    }).when(jdbc).update(anyString(), any(Object[].class));
    doAnswer(call -> { assertTrue(transactions.committed, "ACK must follow commit"); return null; })
        .when(streams).ack(any());
  }

  @Test void staleClaimWithAllStoredImagesIsRepairedWithoutFailureSettlement() {
    when(jdbc.queryForList(startsWith("select id,image_count,per_image from generation_tasks")))
        .thenReturn(List.of(Map.of("id", taskId, "image_count", 2)));
    when(storage.exists("generation/" + taskId + "/0.png")).thenReturn(true);
    when(storage.exists("generation/" + taskId + "/1.png")).thenReturn(true);
    when(storage.get(anyString())).thenAnswer(call -> new java.io.ByteArrayInputStream(TEST_PNG));
    consumer.recoverStaleClaims();
    verify(storage).exists("generation/" + taskId + "/0.png");
    verify(storage).exists("generation/" + taskId + "/1.png");
    verify(jdbc, times(2)).update(startsWith("insert into generation_assets"), eq(taskId), anyInt(), anyString(), eq("image/png"), eq(1), eq(1), eq((long)TEST_PNG.length));
    verify(jdbc).update(startsWith("update generation_tasks set status='reviewing'"), eq(taskId));
    verify(settlement, never()).fail(taskId);
  }

  @Test void staleClaimWithoutCompleteStoredImagesReleasesReservation() {
    when(jdbc.queryForList(startsWith("select id,image_count,per_image from generation_tasks")))
        .thenReturn(List.of(Map.of("id", taskId, "image_count", 2)));
    when(storage.exists("generation/" + taskId + "/0.png")).thenReturn(true);
    when(storage.exists("generation/" + taskId + "/1.png")).thenReturn(false);
    consumer.recoverStaleClaims();
    verify(settlement).fail(taskId);
    verify(jdbc, never()).update(startsWith("insert into generation_assets"), any(Object[].class));
  }

  @Test void staleClaimWithoutAttemptReleasesReservationOnce() {
    when(jdbc.queryForList(startsWith("select id,image_count,per_image from generation_tasks")))
        .thenReturn(List.of(Map.of("id", taskId, "image_count", 2)));
    when(jdbc.queryForList(startsWith("select lifecycle_state"), eq(taskId)))
        .thenReturn(List.of());

    consumer.recoverStaleClaims();

    verify(settlement, times(1)).fail(taskId);
    verify(jdbc).update(startsWith("update generation_tasks set failure_reason"), eq(taskId));
  }

  @Test void staleClaimWithFailedAttemptReleasesReservationOnce() {
    when(jdbc.queryForList(startsWith("select id,image_count,per_image from generation_tasks")))
        .thenReturn(List.of(Map.of("id", taskId, "image_count", 2)));
    when(jdbc.queryForList(startsWith("select lifecycle_state"), eq(taskId)))
        .thenReturn(List.of(Map.of("lifecycle_state", "failed")));

    consumer.recoverStaleClaims();

    verify(settlement, times(1)).fail(taskId);
    verify(jdbc).update(startsWith("update generation_tasks set failure_reason"), eq(taskId));
  }


  @Test void savedImageParameterSnapshotReachesTheProviderWithoutDowngrade() throws Exception {
    var task = new HashMap<String,Object>();
    task.put("status","queued"); task.put("prompt","parameter snapshot"); task.put("aspect_ratio","16:9");
    task.put("resolution","2K"); task.put("image_count",2); task.put("image_parameters", "{\"size\":\"2048x1152\",\"quality\":\"high\",\"outputFormat\":\"webp\",\"outputCompression\":72,\"background\":\"transparent\"}");
    when(jdbc.queryForMap(anyString(),eq(taskId))).thenReturn(task);
    consumer.process(record);
    var captured=org.mockito.ArgumentCaptor.forClass(ImageProvider.Request.class);
    verify(provider).generate(any(),captured.capture());
    var request=captured.getValue();
    assertEquals("2048x1152",request.size()); assertEquals("high",request.quality());
    assertEquals("webp",request.outputFormat()); assertEquals(72,request.outputCompression());
    assertEquals("transparent",request.background());
  }

  @Test void primarySuccessStoresPendingAssetsWithoutCharging() throws Exception {
    consumer.process(record);
    verify(provider).generate(argThat(e -> e.role().equals("primary")), any());
    verify(storage, times(2)).put(anyString(), any(), eq((long)TEST_PNG.length), eq("image/png"));
    verifyNoInteractions(settlement);
    assertEquals(1, attempts().size());
    assertEquals(18, attempts().getFirst().size(), "task_attempts insert must bind SQL plus all columns");
    assertNull(attempts().getFirst().getLast(), "Batch attempts cannot belong to a single image");
    assertEquals(2, writes.stream().filter(w -> w.getFirst().toString().startsWith("insert into generation_assets")).count());
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("status='reviewing'")));
    assertTrue(attempts().getFirst().get(6).toString().contains("aspectRatio"));
    verify(streams).ack(record.getId());
  }

  @Test void reviewPolicyDatabaseFailureRollsBackResultAndLeavesMessageForRetry() throws Exception {
    when(jdbc.queryForObject(startsWith("select review_required"), eq(Boolean.class)))
        .thenThrow(new DataAccessResourceFailureException("review policy unavailable"));

    assertThrows(DataAccessResourceFailureException.class, () -> consumer.process(record));
    assertTrue(transactions.rolledBack);
    verify(provider).generate(any(), any());
    verify(storage, times(2)).put(anyString(), any(), eq((long)TEST_PNG.length), eq("image/png"));
    verify(inbox, never()).complete(anyString(), any());
    verify(streams, never()).ack(any());
    verifyNoInteractions(settlement);
  }

  @Test void partialProviderResultStoresAvailableImagesAndRecordsUpstreamShortfall() throws Exception {
    when(provider.generate(any(), any())).thenReturn(new ImageProvider.Result(
        List.of(new ImageProvider.Image(TEST_PNG, "image/png")), 200, "upstream-1",
        "partial_result:retrieved_1_of_2;requested_2;failed_items=item_download_failed:IOException", 2));
    consumer.process(record);
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verify(provider, never()).generate(argThat(e -> e.role().equals("backup")), any());
    verify(storage, times(1)).put(anyString(), any(), eq((long)TEST_PNG.length), eq("image/png"));
    var attempt = outcomeUpdates().getFirst();
    assertEquals("PartialResult", attempt.get(2));
    assertTrue(String.valueOf(attempt.get(3)).contains("retrieved_1_of_2"));
    assertEquals("upstream-1", attempt.get(6));
    assertEquals(2, attempt.get(7));
  }

  @Test void fullBackupNodeParksTaskWithoutBlockingOrRepeatingPrimary() throws Exception {
    var primary = endpoint("primary");
    var backup = endpoint("backup");
    UUID primaryId = (UUID) primary.get("endpoint_id");
    UUID backupId = (UUID) backup.get("endpoint_id");
    when(jdbc.queryForList(anyString())).thenReturn(List.of(primary, backup));
    when(jdbc.queryForMap(anyString(), eq(taskId))).thenReturn(Map.of(
        "status", "queued", "prompt", "test-only", "aspect_ratio", "1:1", "resolution", "2K",
        "image_count", 2, "user_id", UUID.randomUUID(), "idempotency_key", "task-idempotency"));
    when(jdbc.queryForObject(contains("latest.model_endpoint_id=?"), eq(Long.class), eq(primaryId))).thenReturn(0L);
    when(jdbc.queryForObject(contains("latest.model_endpoint_id=?"), eq(Long.class), eq(backupId))).thenReturn(1L);
    consumer.shutdownWorkers();
    consumer = new GenerationTaskConsumer(streams, leases, inbox, jdbc, new ObjectMapper(), provider, storage,
        cipher, settlement, new TransactionTemplate(transactions), 1, 0, 1, 0);
    when(provider.generate(argThat(e -> e.role().equals("primary")), any()))
        .thenThrow(new HttpImageProvider.ProviderException(400, "bad request"));

    assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), () -> consumer.process(record));

    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verify(provider, never()).generate(argThat(e -> e.role().equals("backup")), any());
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("pending_failover_endpoint_id=?")
        && backupId.equals(w.get(1))));
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("set status='queued'")));
    verify(inbox, never()).complete("generation-worker", eventId);
    verify(streams, never()).ack(record.getId());
  }

  @Test void parkedFailoverResumesOnBackupWhenCapacityOpens() throws Exception {
    var primary = endpoint("primary");
    var backup = endpoint("backup");
    UUID primaryId = (UUID) primary.get("endpoint_id");
    UUID backupId = (UUID) backup.get("endpoint_id");
    UUID userId = UUID.randomUUID();
    var queued = new HashMap<String, Object>();
    queued.put("status", "queued"); queued.put("prompt", "test-only");
    queued.put("aspect_ratio", "1:1"); queued.put("resolution", "2K");
    queued.put("image_count", 2); queued.put("user_id", userId);
    queued.put("idempotency_key", "task-idempotency"); queued.put("pending_failover_endpoint_id", null);
    var parked = new HashMap<>(queued);
    parked.put("pending_failover_endpoint_id", backupId);
    when(jdbc.queryForList(anyString())).thenReturn(List.of(primary, backup));
    when(jdbc.queryForMap(anyString(), eq(taskId))).thenReturn(queued, parked);
    when(jdbc.queryForObject(contains("latest.model_endpoint_id=?"), eq(Long.class), eq(primaryId))).thenReturn(0L);
    when(jdbc.queryForObject(contains("latest.model_endpoint_id=?"), eq(Long.class), eq(backupId))).thenReturn(1L, 0L);
    when(jdbc.queryForObject(startsWith("select coalesce(max(attempt_no)"), eq(Integer.class), eq(taskId)))
        .thenReturn(1, 2);
    consumer.shutdownWorkers();
    consumer = new GenerationTaskConsumer(streams, leases, inbox, jdbc, new ObjectMapper(), provider, storage,
        cipher, settlement, new TransactionTemplate(transactions), 1, 0, 1, 0);
    when(provider.generate(any(), any()))
        .thenThrow(new HttpImageProvider.ProviderException(400, "bad request"))
        .thenReturn(result(2));

    consumer.process(record); // primary fails; backup is full, so park durably
    consumer.process(record); // pending delivery resumes at backup once its slot is free

    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("backup")), any());
    verify(inbox).complete("generation-worker", eventId);
    verify(streams).ack(record.getId());
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("pending_failover_endpoint_id=null")));
  }

  @ParameterizedTest @ValueSource(ints = {429, 500, 502, 503, 504})
  void transientStatusSwitchesToBackupAndRecordsBothAttempts(int status) throws Exception {
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ProviderException(status, "secret upstream body"))
        .thenReturn(result(2));
    consumer.process(record);
    var order = inOrder(provider);
    order.verify(provider).generate(argThat(e -> e.role().equals("primary")), any());
    order.verify(provider).generate(argThat(e -> e.role().equals("backup")), any());
    assertEquals(2, attempts().size());
    var firstOutcome = outcomeUpdates().getFirst();
    assertEquals(status, firstOutcome.get(1));
    assertEquals("ProviderException", firstOutcome.get(2));
    verifyNoInteractions(settlement);
  }

  @ParameterizedTest @ValueSource(ints = {400, 401, 403, 404, 422})
  void explicitProviderRejectionSwitchesAndUsesSharedReleaseWhenBothNodesFail(int status) throws Exception {
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ProviderException(status, "secret"));
    consumer.process(record);
    verify(provider, times(2)).generate(any(), any());
    verify(provider).generate(argThat(e -> e.role().equals("backup")), any());
    verify(settlement).fail(taskId);
    verifyNoInteractions(storage);
    assertFalse(writes.stream().anyMatch(w -> w.getFirst().toString().contains("credit_accounts")));
    verify(inbox).complete("generation-worker", eventId);
    verify(streams).ack(record.getId());
  }

  @ParameterizedTest
  @ValueSource(strings = {"io", "timeout"})
  void ambiguousNetworkOutcomeDoesNotCallBackupOrReleaseReservation(String failureType) throws Exception {
    Exception networkFailure = failureType.equals("timeout")
        ? new HttpTimeoutException("timeout") : new IOException("network");
    when(provider.generate(any(), any())).thenThrow(networkFailure);
    consumer.process(record);
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verify(provider, never()).generate(argThat(e -> e.role().equals("backup")), any());
    verifyNoInteractions(settlement, storage);
    assertEquals(1, attempts().size());
    assertNull(outcomeUpdates().getFirst().get(1));
    assertEquals("unknown", outcomeUpdates().getFirst().get(8));
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("status='reconciliation_required'")));
  }

  @Test void ambiguousNetworkErrorsAreNotEligibleForAutomaticFailover() {
    assertFalse(GenerationTaskConsumer.canFailOver(new IOException("network")));
    assertFalse(GenerationTaskConsumer.canFailOver(new HttpTimeoutException("timeout")));
    assertFalse(GenerationTaskConsumer.canFailOver(new IllegalStateException("invalid key")));
    assertFalse(GenerationTaskConsumer.canFailOver(new InterruptedException()));
  }

  @Test void credentialDecryptionFailureUsesHealthyBackupForImageGeneration() throws Exception {
    var primary = new HashMap<>(endpoint("primary"));
    primary.put("encrypted_secret", "v1:invalid:invalid");
    when(jdbc.queryForList(anyString())).thenReturn(List.of(primary, endpoint("backup")));
    consumer.process(record);
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("backup")), any());
    verify(provider, never()).generate(argThat(e -> e.role().equals("primary")), any());
    verify(storage, times(2)).put(anyString(), any(), eq((long)TEST_PNG.length), eq("image/png"));
    verifyNoInteractions(settlement);
    assertEquals(2, attempts().size());
    assertEquals("primary", attempts().getFirst().get(3));
    assertEquals("backup", attempts().getLast().get(3));
    assertTrue(String.valueOf(outcomeUpdates().getFirst().get(5)).contains("备用节点"));
  }

  @Test void providerErrorDoesNotRetainSensitiveBody() {
    var failure = new HttpImageProvider.ProviderException(401, "sk-private-credential and private prompt");
    assertTrue(failure.getMessage().startsWith("Image provider HTTP 401"));
    assertNull(failure.getCause());
  }

  @Test void duplicateEventDoesNotGenerateOrSettleAgain() {
    when(inbox.begin("generation-worker", eventId)).thenReturn(false);
    consumer.process(record);
    verifyNoInteractions(provider, storage, settlement, jdbc);
    verify(streams).ack(record.getId());
  }

  @Test void existingTerminalTaskDoesNotGenerateOrReleaseAgain() {
    when(jdbc.queryForMap(anyString(), eq(taskId))).thenReturn(Map.of("status", "failed"));
    consumer.process(record);
    verifyNoInteractions(provider, storage, settlement);
    assertTrue(writes.isEmpty());
  }

  @Test void databaseFailureRollsBackAndDoesNotAcknowledge() {
    when(jdbc.queryForMap(anyString(), eq(taskId))).thenThrow(new DataAccessResourceFailureException("test only"));
    assertThrows(DataAccessResourceFailureException.class, () -> consumer.process(record));
    assertTrue(transactions.rolledBack);
    verify(streams, never()).ack(any());
    verify(inbox, never()).complete(anyString(), any());
  }

  @Test void attemptWriteFailureDoesNotCallProviderOrAcknowledgeTheEvent() {
    doThrow(new DataAccessResourceFailureException("test only")).when(jdbc)
        .update(startsWith("insert into task_attempts"), any(Object[].class));
    assertThrows(DataAccessResourceFailureException.class, () -> consumer.process(record));
    verifyNoInteractions(provider, storage, settlement);
    verify(streams, never()).ack(record.getId());
    verify(inbox, never()).complete(anyString(), any());
  }

  @Test void receivedResultOutcomeWriteFailureDoesNotReleaseOrCallBackup() throws Exception {
    doThrow(new DataAccessResourceFailureException("outcome store unavailable")).when(jdbc)
        .update(startsWith("update task_attempts set response_status"), any(Object[].class));
    assertDoesNotThrow(() -> consumer.process(record));
    verify(provider, times(1)).generate(any(), any());
    verifyNoInteractions(settlement);
    verify(inbox).complete("generation-worker", eventId);
    verify(streams).ack(record.getId());
  }

  @Test void interruptedProviderLeavesStartedAttemptForReconciliation() throws Exception {
    when(provider.generate(any(), any())).thenThrow(new InterruptedException("shutdown"));
    try {
      assertThrows(IllegalStateException.class, () -> consumer.process(record));
      assertTrue(Thread.currentThread().isInterrupted());
      assertEquals(1, attempts().size());
      assertEquals(1, outcomeUpdates().size());
      assertEquals("InterruptedException", outcomeUpdates().getFirst().get(2));
      assertEquals("unknown", outcomeUpdates().getFirst().get(8));
      verify(provider, times(1)).generate(any(), any());
      verifyNoInteractions(settlement, storage);
      verify(inbox, never()).complete(anyString(), any());
      verify(streams, never()).ack(any());
    } finally {
      Thread.interrupted();
    }
  }

  @Test void staleAttemptLookupFailureCannotBeTreatedAsNoUpstreamRequest() {
    when(jdbc.queryForList(startsWith("select id,image_count,per_image from generation_tasks")))
        .thenReturn(List.of(Map.of("id", taskId, "image_count", 2)));
    when(jdbc.queryForList(startsWith("select lifecycle_state"), eq(taskId)))
        .thenThrow(new DataAccessResourceFailureException("database unavailable"));
    assertThrows(DataAccessResourceFailureException.class, consumer::recoverStaleClaims);
    verifyNoInteractions(settlement);
    assertTrue(transactions.rolledBack);
  }

  @ParameterizedTest
  @ValueSource(strings = {"started", "unknown", "response_received", "assets_persisting"})
  void staleUncertainAttemptRetainsReservationWithoutAnotherRequest(String lifecycle) {
    when(jdbc.queryForList(startsWith("select id,image_count,per_image from generation_tasks")))
        .thenReturn(List.of(Map.of("id", taskId, "image_count", 2)));
    when(jdbc.queryForList(startsWith("select lifecycle_state"), eq(taskId)))
        .thenReturn(List.of(Map.of("lifecycle_state", lifecycle)));
    consumer.recoverStaleClaims();
    verifyNoInteractions(settlement, provider);
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("status='reconciliation_required'")));
  }

  @Test void redisAckFailureAfterCommitRedeliversWithoutAnotherGeneration() throws Exception {
    when(inbox.begin("generation-worker", eventId)).thenReturn(true, false);
    doThrow(new IllegalStateException("redis unavailable")).doNothing().when(streams).ack(record.getId());
    assertThrows(IllegalStateException.class, () -> consumer.process(record));
    consumer.process(record);
    verify(provider, times(1)).generate(any(), any());
    verify(inbox, times(1)).complete("generation-worker", eventId);
    verify(streams, times(2)).ack(record.getId());
  }

  @Test void settlementFailureRollsBackWithoutAck() throws Exception {
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ProviderException(400, "test"));
    doThrow(new IllegalStateException("ledger mismatch")).when(settlement).fail(taskId);
    assertThrows(IllegalStateException.class, () -> consumer.process(record));
    assertTrue(transactions.rolledBack);
    verify(streams, never()).ack(any());
  }

  @Test void failureSettlementKeepsClaimUntilTaskIsTerminal() throws Exception {
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ProviderException(400, "test"));
    consumer.process(record);
    var order = inOrder(jdbc, settlement);
    order.verify(jdbc).queryForList(startsWith("select id from generation_tasks"), eq(taskId), any(UUID.class));
    order.verify(settlement).fail(taskId);
    order.verify(jdbc).update(startsWith("update generation_tasks set claim_token=null"), eq(taskId), any(UUID.class));
    verify(streams).ack(record.getId());
  }

  @Test void lostClaimCannotReleaseAnotherWorkersReservation() throws Exception {
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ProviderException(400, "test"));
    when(jdbc.queryForList(startsWith("select id from generation_tasks"), any(Object[].class)))
        .thenReturn(List.of());
    consumer.process(record);
    verifyNoInteractions(settlement);
    verify(jdbc, never()).update(startsWith("update generation_tasks set claim_token=null"), any(Object[].class));
  }

  @Test void storageFailureCreatesNoReviewRowsAndRequiresReconciliation() {
    doThrow(new IllegalStateException("Object write failed")).when(storage).put(anyString(), any(), anyLong(), anyString());
    consumer.process(record);
    verifyNoInteractions(settlement);
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("status='reconciliation_required'")));
    assertFalse(writes.stream().anyMatch(w -> w.getFirst().toString().contains("insert into generation_assets")));
  }

  @Test void htmlSchedulesImmediateStorageCheckWithoutRepeatingGeneration() throws Exception {
    when(provider.generate(any(),any())).thenThrow(new HttpImageProvider.ResultRetrievalException(200,"invalid_html"));
    consumer.process(record);
    verify(provider,times(1)).generate(any(),any());
    verify(jdbc).update(startsWith("insert into generation_reconciliations"),eq(taskId),eq(true),eq(true));
    verifyNoInteractions(settlement,storage);
    verify(streams).ack(record.getId());
  }

  @Test void successfulUpstreamResponseWithUnretrievableResultRequiresReconciliation() throws Exception {
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ResultRetrievalException());
    consumer.process(record);
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verifyNoInteractions(settlement, storage);
    verify(streams).ack(record.getId());
    assertEquals(1, attempts().size());
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("status='reconciliation_required'")));
    assertFalse(writes.stream().anyMatch(w -> w.getFirst().toString().contains("insert into generation_assets")));
  }

  @Test void absentConfigurationReleasesWithoutCallingProvider() {
    when(jdbc.queryForList(anyString())).thenReturn(List.of());
    consumer.process(record);
    verify(settlement).fail(taskId);
    verifyNoInteractions(provider, storage);
  }

  @Test void ambiguousModelsAreNeverMixed() {
    var other = new HashMap<>(endpoint("backup"));
    other.put("model_id", UUID.randomUUID());
    when(jdbc.queryForList(anyString())).thenReturn(List.of(endpoint("primary"), other));
    consumer.process(record);
    verify(settlement).fail(taskId);
    verifyNoInteractions(provider, storage);
  }

  @Test void tooManyImagesNeverCreatesReviewRows() throws Exception {
    when(provider.generate(any(), any())).thenReturn(result(3));
    consumer.process(record);
    verifyNoInteractions(settlement, storage);
    verify(provider, times(1)).generate(any(), any());
    assertTrue(writes.stream().anyMatch(w -> w.getFirst().toString().contains("status='reconciliation_required'")));
    assertFalse(writes.stream().anyMatch(w -> w.getFirst().toString().contains("insert into generation_assets")));
  }

  @Test void pollReturnsWhileProviderIsRunningAndReadsNewMessagesWhenPendingIsInFlight() throws Exception {
    consumer.shutdownWorkers();
    consumer = new GenerationTaskConsumer(streams, leases, inbox, jdbc, new ObjectMapper(), provider, storage,
        cipher, settlement, new TransactionTemplate(transactions), 2);
    var lease = new ConsumerLease.Lease("test", "test", true);
    when(leases.acquire(anyString())).thenReturn(lease);
    when(streams.batchSize()).thenReturn(10);
    when(streams.readPending("generation-worker", "0")).thenReturn(List.of(record));
    var secondRecord = StreamRecords.newRecord().in("test-stream").ofMap(Map.<Object, Object>of(
        "event_id", UUID.randomUUID().toString(), "event_type", "unrelated.event", "payload", "{}"))
        .withId(RecordId.of("2-0"));
    when(streams.read("generation-worker")).thenReturn(List.of(secondRecord));
    CountDownLatch providerStarted = new CountDownLatch(1);
    CountDownLatch releaseProvider = new CountDownLatch(1);
    when(provider.generate(any(), any())).thenAnswer(call -> {
      providerStarted.countDown();
      assertTrue(releaseProvider.await(3, TimeUnit.SECONDS));
      return result(2);
    });
    try {
      assertTimeoutPreemptively(java.time.Duration.ofSeconds(1), consumer::poll);
      assertTrue(providerStarted.await(1, TimeUnit.SECONDS), "task should start on a worker thread");
      consumer.poll();
      verify(streams, atLeastOnce()).read("generation-worker");
      verify(leases, times(2)).release(lease);
    } finally {
      releaseProvider.countDown();
      consumer.shutdownWorkers();
    }
  }

  @Test void explicitUpstreamErrorIsPersistedAndFailsOver() throws Exception {
    var diagnostic = "Image provider HTTP 200: upstream_error_2xx;code=content_policy_violation;request_id=req-123";
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.UpstreamErrorException(200, diagnostic))
        .thenReturn(result(2));
    consumer.process(record);
    var attempt = outcomeUpdates().getFirst();
    assertEquals(200, attempt.get(1));
    assertEquals("UpstreamErrorException", attempt.get(2));
    assertTrue(attempt.get(3).toString().contains("content_policy_violation"));
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("backup")), any());
  }

  @Test void successfulUpstreamResponseStatusAndRetrievalDiagnosticArePersistedWithoutFailover() throws Exception {
    var diagnostic = "response_shape:data_missing;content_type=application/json;root_fields=message";
    when(provider.generate(any(), any())).thenThrow(new HttpImageProvider.ResultRetrievalException(200, diagnostic));
    consumer.process(record);
    var attempt = outcomeUpdates().getFirst();
    assertEquals(200, attempt.get(1));
    assertEquals("ResultRetrievalException", attempt.get(2));
    assertTrue(attempt.get(3).toString().contains(diagnostic));
    verify(provider, times(1)).generate(argThat(e -> e.role().equals("primary")), any());
    verify(provider, never()).generate(argThat(e -> e.role().equals("backup")), any());
  }

  @Test void malformedMessageRollsBackInsteadOfBeingAcknowledged() {
    var bad = StreamRecords.newRecord().in("test-stream").ofMap(Map.<Object, Object>of(
        "event_id", eventId.toString(), "event_type", "generation.task.queued", "payload", "bad-json"))
        .withId(RecordId.of("2-0"));
    assertThrows(IllegalArgumentException.class, () -> consumer.process(bad));
    assertTrue(transactions.rolledBack);
    verifyNoInteractions(provider, settlement);
    verify(streams, never()).ack(any());
  }

  private List<List<Object>> attempts() {
    return writes.stream().filter(w -> w.getFirst().toString().startsWith("insert into task_attempts")).toList();
  }
  private List<List<Object>> outcomeUpdates() {
    return writes.stream().filter(w -> w.getFirst().toString().startsWith("update task_attempts set response_status")).toList();
  }
  private Map<String, Object> endpoint(String role) {
    return Map.ofEntries(Map.entry("endpoint_id", UUID.randomUUID()), Map.entry("model_id", modelId), Map.entry("role", role),
        Map.entry("protocol", "openai_images"), Map.entry("base_url", "https://example.invalid/v1"), Map.entry("timeout_ms", 1000),
        Map.entry("provider_model_id", "gpt-image-2"), Map.entry("provider_code", "test-provider"), Map.entry("configured", true),
        Map.entry("reference_image", true), Map.entry("encrypted_secret", cipher.encrypt("test-key")));
  }
  private ImageProvider.Result result(int count) {
    return new ImageProvider.Result(Collections.nCopies(count, new ImageProvider.Image(TEST_PNG, "image/png")), 200);
  }
  private static class TrackingTransactions extends AbstractPlatformTransactionManager {
    boolean committed, rolledBack;
    protected Object doGetTransaction() { return new Object(); }
    protected void doBegin(Object transaction, TransactionDefinition definition) {}
    protected void doCommit(DefaultTransactionStatus status) { committed = true; }
    protected void doRollback(DefaultTransactionStatus status) { rolledBack = true; }
  }
}
