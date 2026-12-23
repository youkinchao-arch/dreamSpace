package com.dreamspace.user.auth;

import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class UserAuthConfiguration {
  @Bean
  FilterRegistrationBean<CorsFilter> userCorsFilter(Environment environment) {
    CorsConfiguration configuration = new CorsConfiguration();
    // Production serves the UI and API on one origin, reconstructed by the host gateway.
    if (!environment.matchesProfiles("prod", "production")) {
      configuration.setAllowedOrigins(List.of("http://127.0.0.1:5173", "http://localhost:5173"));
    }
    configuration.setAllowedMethods(List.of("GET", "POST", "PATCH", "DELETE", "OPTIONS"));
    configuration.setAllowedHeaders(List.of("Content-Type", "Authorization", "X-Request-Id", "Idempotency-Key"));
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/user/**", configuration);
    FilterRegistrationBean<CorsFilter> bean = new FilterRegistrationBean<>(new CorsFilter(source));
    bean.setOrder(1);
    return bean;
  }
}
