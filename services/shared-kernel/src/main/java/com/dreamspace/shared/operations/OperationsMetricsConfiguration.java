package com.dreamspace.shared.operations;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.beans.factory.ObjectProvider;

@Configuration(proxyBeanMethods=false)
public class OperationsMetricsConfiguration {
  @Bean
  public OperationsJobRunRecorder operationsJobRunRecorder(ObjectProvider<JdbcTemplate> jdbc, @Value("${spring.application.name:service}") String service) {
    return new OperationsJobRunRecorder(jdbc.getIfAvailable(), service);
  }
  @Bean
  @ConditionalOnMissingBean(name="taskScheduler")
  public ThreadPoolTaskScheduler taskScheduler() {
    // Preserve the default business scheduler instead of making metrics its implicit replacement.
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("scheduling-");
    return scheduler;
  }
  @Bean
  public ThreadPoolTaskScheduler operationsMetricsScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("operations-metrics-");
    scheduler.setDaemon(true);
    scheduler.setWaitForTasksToCompleteOnShutdown(false);
    return scheduler;
  }
}
