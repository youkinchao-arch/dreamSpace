package com.dreamspace.admin.auth;
import org.springframework.context.annotation.*;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.web.cors.*;
import org.springframework.web.filter.CorsFilter;
import java.util.List;
@Configuration public class AdminAuthConfiguration {
  @Bean FilterRegistrationBean<AdminAuthFilter> adminAuthFilter(AdminAuthService s, @org.springframework.beans.factory.annotation.Autowired(required=false) org.springframework.jdbc.core.JdbcTemplate jdbc){var b=new FilterRegistrationBean<AdminAuthFilter>();b.setFilter(new AdminAuthFilter(s,jdbc));b.addUrlPatterns("/api/admin/*");b.setOrder(10);return b;}
  @Bean FilterRegistrationBean<CorsFilter> adminCorsFilter(){var c=new CorsConfiguration();c.setAllowedOrigins(List.of("http://127.0.0.1:5174","http://localhost:5174"));c.setAllowedMethods(List.of("GET","POST","PUT","PATCH","DELETE","OPTIONS"));c.setAllowedHeaders(List.of("Content-Type","Authorization","X-Request-Id"));var source=new UrlBasedCorsConfigurationSource();source.registerCorsConfiguration("/api/admin/**",c);var b=new FilterRegistrationBean<>(new CorsFilter(source));b.setOrder(1);return b;}
}
