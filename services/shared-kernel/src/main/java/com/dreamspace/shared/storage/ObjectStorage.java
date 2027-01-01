package com.dreamspace.shared.storage;

import java.io.InputStream;

public interface ObjectStorage {
  void put(String key, InputStream data, long length, String contentType);
  InputStream get(String key);
  /** File uploads and bounded reads avoid buffering an entire private clip. */
  default void putFile(String key,java.nio.file.Path file,String contentType,String sha256) throws java.io.IOException {
    try(var in=java.nio.file.Files.newInputStream(file)) { put(key,in,java.nio.file.Files.size(file),contentType); }
  }
  default InputStream open(String key,long start,long length,long total) throws java.io.IOException {
    var input=get(key);
    try { input.skipNBytes(start); return input; }
    catch (java.io.IOException | RuntimeException failure) { input.close(); throw failure; }
  }
  boolean exists(String key);
  void delete(String key);
}
