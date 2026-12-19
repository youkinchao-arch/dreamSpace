package com.dreamspace.admin;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import com.dreamspace.shared.web.SharedWebConfiguration;

@SpringBootApplication
@Import(SharedWebConfiguration.class)
public class AdminApiApplication {
  public static void main(String[] args) { SpringApplication.run(AdminApiApplication.class, args); }
}
