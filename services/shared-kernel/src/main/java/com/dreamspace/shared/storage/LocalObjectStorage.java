package com.dreamspace.shared.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Development-safe storage with S3-like object semantics and path traversal protection. */
public class LocalObjectStorage implements ObjectStorage {
  private final Path root;
  public LocalObjectStorage(StorageProperties properties) {
    if (!"local".equalsIgnoreCase(properties.backend()))
      throw new IllegalStateException("Unsupported object storage backend: " + properties.backend());
    this.root = Paths.get(properties.root()).toAbsolutePath().normalize();
    try { Files.createDirectories(root); } catch (IOException e) { throw new IllegalStateException("Cannot create object root", e); }
  }
  private Path resolve(String key) {
    if (key == null || key.isBlank() || key.contains("\\") || key.startsWith("/")) throw new IllegalArgumentException("Invalid object key");
    Path path = root.resolve(key).normalize();
    if (!path.startsWith(root)) throw new IllegalArgumentException("Object key escapes storage root");
    return path;
  }
  public void put(String key, InputStream data, long length, String contentType) {
    try { Path path = resolve(key); Files.createDirectories(path.getParent()); Files.copy(data, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
    catch (IOException e) { throw new IllegalStateException("Object write failed", e); }
  }
  public InputStream get(String key) { try { return Files.newInputStream(resolve(key)); } catch (IOException e) { throw new IllegalStateException("Object read failed", e); } }
  public boolean exists(String key) {
    Path path = resolve(key);
    if (!Files.isDirectory(root) || !Files.isReadable(root))
      throw new IllegalStateException("Object root is unavailable");
    if (Files.exists(path)) return true;
    if (Files.notExists(path)) return false;
    throw new IllegalStateException("Object status is unavailable");
  }
  public void delete(String key) {
    try { Files.deleteIfExists(resolve(key)); }
    catch (IOException e) { throw new IllegalStateException("Object delete failed", e); }
  }
}
