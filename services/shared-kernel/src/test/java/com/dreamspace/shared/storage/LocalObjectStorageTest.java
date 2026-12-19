package com.dreamspace.shared.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

class LocalObjectStorageTest {
  @Test
  void writesReadsAndRejectsTraversal() throws Exception {
    var root = Files.createTempDirectory("dreamspace-objects");
    var storage = new LocalObjectStorage(new StorageProperties("local", root.toString(), "dreamspace", ""));
    storage.put("tasks/task-1/result.png", new ByteArrayInputStream("image".getBytes(StandardCharsets.UTF_8)), 5, "image/png");
    assertTrue(storage.exists("tasks/task-1/result.png"));
    assertEquals("image", new String(storage.get("tasks/task-1/result.png").readAllBytes(), StandardCharsets.UTF_8));
    assertThrows(IllegalArgumentException.class, () -> storage.put("../escape", new ByteArrayInputStream(new byte[0]), 0, ""));
    assertThrows(IllegalArgumentException.class, () -> storage.exists("/absolute"));
  }

  @Test
  void refusesNonLocalBackendInsteadOfSilentlyWritingToDisk() throws Exception {
    var root = Files.createTempDirectory("dreamspace-objects-backend");
    IllegalStateException error = assertThrows(IllegalStateException.class,
        () -> new LocalObjectStorage(new StorageProperties("s3", root.toString(), "dreamspace", "https://objects.example")));
    assertTrue(error.getMessage().contains("Unsupported object storage backend"));
  }
}
