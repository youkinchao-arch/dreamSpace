package com.dreamspace.user;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import com.dreamspace.shared.web.SharedWebConfiguration;
import com.dreamspace.shared.operations.ServiceInstanceMetricsCollector;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
@Import({SharedWebConfiguration.class, ServiceInstanceMetricsCollector.class})
public class UserApiApplication {
  public static void main(String[] args) { SpringApplication.run(UserApiApplication.class, args); }
}
