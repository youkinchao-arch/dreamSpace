package com.dreamspace.shared.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StorageDiagnosticsTest {
  @Test void localDirectoryReportsHealthyWithoutExternalProbe() throws Exception {
    Path root = Files.createTempDirectory("dreamspace-storage-");
    Map<String,Object> result = new StorageDiagnostics(
        new StorageProperties("local", root.toString(), "dreamspace", ""),
        new LocalObjectStorage(new StorageProperties("local", root.toString(), "dreamspace", "")))
        .snapshot(false);
    assertEquals("healthy", result.get("status"));
    assertEquals("not_requested", result.get("probeStatus"));
    assertEquals(true, result.get("rootReadable"));
    assertEquals(true, result.get("rootWritable"));
  }

  @Test void s3ConfigurationDoesNotProbeUntilExplicitlyRequested() {
    ObjectStorage storage = mock(ObjectStorage.class);
    Map<String,Object> result = new StorageDiagnostics(
        new StorageProperties("s3-compatible", ".runtime/objects", "bucket", "https://objects.example",
            "access", "secret", "us-east-1", true, 5, 30), storage).snapshot(false);
    assertEquals("unknown", result.get("status"));
    assertEquals("not_requested", result.get("probeStatus"));
    verifyNoInteractions(storage);
    assertFalse(result.toString().contains("secret"));
  }

  @Test void explicitProbeUsesExistsOnlyAndDoesNotWriteOrDelete() {
    ObjectStorage storage = mock(ObjectStorage.class);
    when(storage.exists(anyString())).thenReturn(true);
    Map<String,Object> result = new StorageDiagnostics(
        new StorageProperties("s3-compatible", ".runtime/objects", "bucket", "https://objects.example",
            "access", "secret", "us-east-1", true, 5, 30), storage).snapshot(true);
    assertEquals("healthy", result.get("status"));
    assertEquals("healthy", result.get("probeStatus"));
    verify(storage).exists("__dreamspace_healthcheck__/read-only-probe");
    verify(storage, never()).put(anyString(), any(), anyLong(), anyString());
    verify(storage, never()).get(anyString());
  }

  @Test void incompleteS3ConfigurationIsCriticalWithoutCallingStorage() {
    ObjectStorage storage = mock(ObjectStorage.class);
    Map<String,Object> result = new StorageDiagnostics(
        new StorageProperties("s3", ".runtime/objects", "", "bad endpoint", "", "", "us-east-1", true, 5, 30), storage)
        .snapshot(true);
    assertEquals("critical", result.get("status"));
    assertEquals("incomplete", result.get("configStatus"));
    verifyNoInteractions(storage);
    assertFalse(result.toString().contains("secret"));
  }
}
