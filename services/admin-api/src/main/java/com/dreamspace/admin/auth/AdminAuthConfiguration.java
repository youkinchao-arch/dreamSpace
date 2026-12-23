package com.dreamspace.admin.auth;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class AdminAuthConfiguration {
  @Bean
  FilterRegistrationBean<AdminAuthFilter> adminAuthFilter(AdminAuthService service,
      @Autowired(required = false) JdbcTemplate jdbc) {
    var bean = new FilterRegistrationBean<>(new AdminAuthFilter(service, jdbc));
    bean.addUrlPatterns("/api/admin/*");
    bean.setOrder(10);
    return bean;
  }

  @Bean
  FilterRegistrationBean<CorsFilter> adminCorsFilter(Environment environment) {
    var configuration = new CorsConfiguration();
    // Production serves the UI and API on one origin, reconstructed by the host gateway.
    if (!environment.matchesProfiles("prod", "production")) {
      configuration.setAllowedOrigins(List.of("http://127.0.0.1:5174", "http://localhost:5174"));
    }
    configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    configuration.setAllowedHeaders(List.of("Content-Type", "Authorization", "X-Request-Id"));
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/admin/**", configuration);
    var bean = new FilterRegistrationBean<>(new CorsFilter(source));
    bean.setOrder(1);
    return bean;
  }
}
