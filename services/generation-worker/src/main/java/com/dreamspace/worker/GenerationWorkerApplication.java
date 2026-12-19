package com.dreamspace.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import com.dreamspace.shared.web.SharedWebConfiguration;
import com.dreamspace.shared.queue.QueueConfiguration;
import com.dreamspace.shared.operations.ServiceInstanceMetricsCollector;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@Import({SharedWebConfiguration.class, QueueConfiguration.class, ServiceInstanceMetricsCollector.class})
@EnableScheduling
public class GenerationWorkerApplication {
  public static void main(String[] args) { SpringApplication.run(GenerationWorkerApplication.class, args); }
}
