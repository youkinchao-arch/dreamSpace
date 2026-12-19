package com.dreamspace.shared.storage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ObjectStorageConfiguration {
  @Bean
  GenerationAssetLifecycle generationAssetLifecycle(org.springframework.jdbc.core.JdbcTemplate jdbc, ObjectStorage storage) {
    return new GenerationAssetLifecycle(jdbc, storage);
  }
  @Bean
  @ConditionalOnProperty(name = "dream-space.storage.backend", havingValue = "local", matchIfMissing = true)
  LocalObjectStorage localObjectStorage(StorageProperties properties) {
    return new LocalObjectStorage(properties);
  }

  @Bean
  @ConditionalOnProperty(name = "dream-space.storage.backend", havingValue = "s3")
  S3ObjectStorage s3ObjectStorage(StorageProperties properties) {
    return new S3ObjectStorage(properties);
  }

  @Bean
  @ConditionalOnProperty(name = "dream-space.storage.backend", havingValue = "s3-compatible")
  S3ObjectStorage s3CompatibleObjectStorage(StorageProperties properties) {
    return new S3ObjectStorage(properties);
  }
}
