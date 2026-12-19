package com.dreamspace.shared.storage;

import java.io.InputStream;

public interface ObjectStorage {
  void put(String key, InputStream data, long length, String contentType);
  InputStream get(String key);
  boolean exists(String key);
  void delete(String key);
}
