package com.dreamspace.shared.queue;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ComponentScan;
import com.dreamspace.shared.storage.StorageProperties;
import com.dreamspace.shared.storage.ObjectStorageConfiguration;

@Configuration
@EnableConfigurationProperties({QueueProperties.class, StorageProperties.class})
@ComponentScan(basePackageClasses = QueueConfiguration.class)
@org.springframework.context.annotation.Import({ObjectStorageConfiguration.class, ProductionQueueConfigurationGuard.class})
public class QueueConfiguration {}
