package com.foodnotfound.config;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
/**
 * Lets the web pages (served from another port, e.g. Live Server on 5500) call the API under /api/**:
 * the browser's cross-origin rule (CORS) would block those calls otherwise.
 */
@Configuration
public class CorsConfig {
 @Bean public WebMvcConfigurer corsConfigurer() {
  return new WebMvcConfigurer() {
   @Override public void addCorsMappings(CorsRegistry registry) {
    registry.addMapping("/api/**").allowedOriginPatterns("*")
      .allowedMethods("GET","POST","PUT","PATCH","DELETE","OPTIONS").allowedHeaders("*");
   }
  };
 }
}
