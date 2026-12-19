package com.dreamspace.shared.migrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class MigrationNamingTest {
  private static final Pattern NAME = Pattern.compile("V(\\d+)__[^/]+\\.sql");

  @Test
  void migrationVersionsAreUniqueAndWellFormed() throws IOException {
    Path root = projectRoot();
    List<Path> files;
    try (var paths = Files.list(root.resolve("database/migrations"))) {
      files = paths.filter(path -> path.getFileName().toString().endsWith(".sql")).sorted().toList();
    }
    assertFalse(files.isEmpty(), "database migrations must exist");

    Set<Integer> versions = new HashSet<>();
    for (Path file : files) {
      Matcher matcher = NAME.matcher(file.getFileName().toString());
      assertTrue(matcher.matches(), "invalid migration name: " + file.getFileName());
      int version = Integer.parseInt(matcher.group(1));
      assertTrue(version > 0, "migration version must be positive: " + file.getFileName());
      assertTrue(versions.add(version), "duplicate migration version: V" + version);
    }
    assertEquals(files.size(), versions.size());
  }

  private static Path projectRoot() {
    Path path = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    while (path != null && !Files.isDirectory(path.resolve("database/migrations"))) {
      path = path.getParent();
    }
    if (path == null) throw new IllegalStateException("database/migrations not found");
    return path;
  }
}
