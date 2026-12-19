package com.dreamspace.shared.web;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import com.dreamspace.shared.queue.QueueConfiguration;
import com.dreamspace.shared.storage.ProductionConfigurationGuard;

@Configuration
@EnableScheduling
@Import({QueueConfiguration.class, BuildInfoContributor.class, ProductionConfigurationGuard.class})
public class SharedWebConfiguration {
  @Bean
  RequestIdFilter requestIdFilter() { return new RequestIdFilter(); }
}
