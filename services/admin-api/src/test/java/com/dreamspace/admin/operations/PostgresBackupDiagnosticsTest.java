package com.dreamspace.admin.operations;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PostgresBackupDiagnosticsTest {
  @TempDir Path temp;

  @Test void missingDirectoryIsSafeAndReadOnly() {
    Path missing = temp.resolve("missing");
    Map<String, Object> result = new PostgresBackupDiagnostics(missing, "dreamspace_dev").snapshot();
    assertEquals("unavailable", result.get("status"));
    assertEquals(true, result.get("readOnly"));
    assertEquals(false, result.get("directoryExists"));
    assertEquals(0, ((List<?>) result.get("archives")).size());
  }

  @Test void validArchiveAndManifestAreReportedComplete() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content", StandardCharsets.UTF_8);
    String sha = sha256(archive);
    long size = Files.size(archive);
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".sha256"), sha + "  " + archive.getFileName() + "\n");
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".manifest"),
        "archive_file=" + archive.getFileName() + "\nsha256=" + sha + "\narchive_size_bytes=" + size + "\n");

    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals("healthy", result.get("status"));
    assertEquals(1L, result.get("completeCount"));
    assertEquals(0L, result.get("invalidCount"));
    assertEquals(archive.getFileName().toString(), result.get("latestCompleteArchive"));
    assertEquals("not_recorded", result.get("restoreVerification"));
    assertEquals("not_configured", result.get("freshnessPolicyStatus"));
    assertEquals("not_configured", result.get("freshnessStatus"));
  }

  @Test void configuredFreshnessDistinguishesFreshAndStaleArchives() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content", StandardCharsets.UTF_8);
    String sha = sha256(archive);
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".sha256"), sha + "  " + archive.getFileName() + "\n");
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".manifest"),
        "archive_file=" + archive.getFileName() + "\nsha256=" + sha + "\narchive_size_bytes=" + Files.size(archive) + "\n");
    Files.setLastModifiedTime(archive, FileTime.from(Instant.parse("2026-10-01T00:00:00Z")));
    Clock checkedAt = Clock.fixed(Instant.parse("2026-10-02T00:00:00Z"), java.time.ZoneOffset.UTC);

    Map<String, Object> fresh = new PostgresBackupDiagnostics(temp, "dreamspace_dev", "48", checkedAt).snapshot();
    assertEquals("configured", fresh.get("freshnessPolicyStatus"));
    assertEquals("fresh", fresh.get("freshnessStatus"));
    assertEquals(86400L, fresh.get("latestCompleteAgeSeconds"));
    assertEquals("healthy", fresh.get("status"));

    Map<String, Object> stale = new PostgresBackupDiagnostics(temp, "dreamspace_dev", "12", checkedAt).snapshot();
    assertEquals("stale", stale.get("freshnessStatus"));
    assertEquals("warning", stale.get("status"));
  }

  @Test void invalidFreshnessPolicyIsVisibleAndCritical() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content", StandardCharsets.UTF_8);
    String sha = sha256(archive);
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".sha256"), sha + "  " + archive.getFileName() + "\n");
    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev", "not-a-number", Clock.systemUTC()).snapshot();
    assertEquals("invalid", result.get("freshnessPolicyStatus"));
    assertEquals("invalid_policy", result.get("freshnessStatus"));
    assertEquals("critical", result.get("status"));
  }

  @Test void validRecoveryEvidenceIsBoundToArchiveAndCounts() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content", StandardCharsets.UTF_8);
    String sha = sha256(archive);
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".sha256"), sha + "  " + archive.getFileName() + "\n");
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".manifest"),
        "archive_file=" + archive.getFileName() + "\nsha256=" + sha + "\narchive_size_bytes=" + Files.size(archive) + "\n");
    Files.writeString(temp.resolve("recovery-drill.properties"), """
        schema_version=1
        status=passed
        scope=temporary_database
        verified_at=2026-10-02T01:30:00Z
        archive_file=dreamspace_dev-20261002T010203Z.dump
        archive_sha256=%s
        source_generation_tasks=237
        restored_generation_tasks=237
        source_credit_transactions=526
        restored_credit_transactions=526
        source_outbox_events=10
        restored_outbox_events=10
        source_inbox_events=8
        restored_inbox_events=8
        """.formatted(sha));

    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals("passed", result.get("restoreVerification"));
    Map<?, ?> recovery = (Map<?, ?>) result.get("recoveryVerification");
    assertEquals("passed", recovery.get("status"));
    assertEquals(237L, ((Map<?, ?>) recovery.get("coreTableCounts")).get("generation_tasks"));
  }

  @Test void recoveryEvidenceWithChangedArchiveIsRejected() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content", StandardCharsets.UTF_8);
    String sha = sha256(archive);
    Files.writeString(archive.resolveSibling(archive.getFileName() + ".sha256"), sha + "  " + archive.getFileName() + "\n");
    Files.writeString(temp.resolve("recovery-drill.properties"), """
        schema_version=1
        status=passed
        scope=temporary_database
        verified_at=2026-10-02T01:30:00Z
        archive_file=dreamspace_dev-20261002T010203Z.dump
        archive_sha256=0000000000000000000000000000000000000000000000000000000000000000
        source_generation_tasks=1
        restored_generation_tasks=1
        source_credit_transactions=1
        restored_credit_transactions=1
        source_outbox_events=1
        restored_outbox_events=1
        source_inbox_events=1
        restored_inbox_events=1
        """);
    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals("invalid", result.get("restoreVerification"));
  }

  @Test void checksumMismatchIsReportedWithoutChangingFiles() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content", StandardCharsets.UTF_8);
    Path checksum = archive.resolveSibling(archive.getFileName() + ".sha256");
    Files.writeString(checksum, "0000000000000000000000000000000000000000000000000000000000000000  " + archive.getFileName() + "\n");
    byte[] archiveBefore = Files.readAllBytes(archive);
    byte[] checksumBefore = Files.readAllBytes(checksum);

    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals("critical", result.get("status"));
    assertEquals(1L, result.get("invalidCount"));
    Map<?, ?> row = (Map<?, ?>) ((List<?>) result.get("archives")).get(0);
    assertEquals("checksum_failed", row.get("state"));
    assertArrayEquals(archiveBefore, Files.readAllBytes(archive));
    assertArrayEquals(checksumBefore, Files.readAllBytes(checksum));
  }

  @Test void legacyAbsoluteChecksumPathIsSupported() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "legacy-archive");
    Files.writeString(Path.of(archive + ".sha256"), sha256(archive) + "  " + archive + "\n");
    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals(1L, result.get("completeCount"));
    assertEquals("not_performed", result.get("catalogVerification"));
    assertEquals("not_recorded", result.get("restoreVerification"));
  }

  @Test void missingChecksumAndManifestMismatchAreSeparateFailures() throws Exception {
    Path first = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Path second = temp.resolve("dreamspace_dev-20261002T020203Z.dump");
    Files.writeString(first, "no-checksum");
    Files.writeString(second, "mismatch");
    Files.writeString(Path.of(second + ".sha256"), sha256(second) + "  " + second.getFileName());
    Files.writeString(Path.of(second + ".manifest"), "archive_file=wrong.dump\nsha256=wrong\narchive_size_bytes=0\n");
    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals(2L, result.get("invalidCount"));
    List<?> rows = (List<?>) result.get("archives");
    assertEquals("missing_checksum", ((Map<?, ?>) rows.get(0)).get("state"));
    assertEquals("manifest_mismatch", ((Map<?, ?>) rows.get(1)).get("state"));
  }

  @Test void ignoresOtherDatabasesTemporaryFilesAndSymlinkArchives() throws Exception {
    Files.writeString(temp.resolve("other-20261002T010203Z.dump"), "other");
    Files.writeString(temp.resolve("dreamspace_dev-20261002T010203Z.dump.tmp.123"), "partial");
    Files.createSymbolicLink(temp.resolve("dreamspace_dev-20261002T010203Z.dump"), temp.resolve("other-20261002T010203Z.dump"));
    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals(0, result.get("archiveCount"));
    assertEquals("warning", result.get("status"));
  }

  @Test void checksumPointingToAnotherArchiveIsRejected() throws Exception {
    Path archive = temp.resolve("dreamspace_dev-20261002T010203Z.dump");
    Files.writeString(archive, "archive-content");
    Files.writeString(Path.of(archive + ".sha256"), sha256(archive) + "  other.dump");
    Map<String, Object> result = new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot();
    assertEquals(1L, result.get("invalidCount"));
    assertNull(result.get("latestCompleteArchive"));
  }


  @Test void invalidCountsAndFutureTimeCannotBecomeRecoverySuccess() throws Exception {
    validRecoveryEvidenceIsBoundToArchiveAndCounts();
    Path evidence = temp.resolve("recovery-drill.properties");
    String valid = Files.readString(evidence);
    for (String invalid : List.of(
        valid.replace("restored_generation_tasks=237", "restored_generation_tasks=236"),
        valid.replace("source_inbox_events=8", "source_inbox_events=bad"),
        valid.replace("2026-10-02T01:30:00Z", "2099-10-02T01:30:00Z"),
        valid.replace("scope=temporary_database", "scope=production"))) {
      Files.writeString(evidence, invalid);
      assertEquals("invalid", new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot().get("restoreVerification"));
      assertEquals(invalid, Files.readString(evidence));
    }
  }

  @Test void recoveryEvidenceSymlinkIsNotRead() throws Exception {
    Path target = temp.resolve("external-evidence");
    Files.writeString(target, "not-an-evidence-file");
    Files.createSymbolicLink(temp.resolve("recovery-drill.properties"), target);
    assertEquals("not_recorded", new PostgresBackupDiagnostics(temp, "dreamspace_dev").snapshot().get("restoreVerification"));
  }

  private static String sha256(Path path) throws Exception {
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
    StringBuilder result = new StringBuilder();
    for (byte value : digest) result.append(String.format(Locale.ROOT, "%02x", value));
    return result.toString();
  }
}
