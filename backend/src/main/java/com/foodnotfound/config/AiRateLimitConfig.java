package com.foodnotfound.config;

import com.foodnotfound.service.AiRateLimiter;
import com.foodnotfound.service.AuthManager;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Applies {@link AiRateLimiter} to every endpoint that can call the AI model. */
@Configuration
public class AiRateLimitConfig implements WebMvcConfigurer {
 private final AiRateLimiter limiter;
 private final AuthManager auth;

 public AiRateLimitConfig(AiRateLimiter limiter, AuthManager auth) {
  this.limiter = limiter;
  this.auth = auth;
 }

 @Override
 public void addInterceptors(InterceptorRegistry registry) {
  registry.addInterceptor(new HandlerInterceptor() {
   @Override
   public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
    if("OPTIONS".equalsIgnoreCase(request.getMethod())) return true; // CORS preflight costs nothing
    String user = auth.optionalUser(request.getHeader("Authorization"));
    limiter.check(user != null ? user : "ip:" + request.getRemoteAddr());
    return true;
   }
  }).addPathPatterns("/api/ai/**", "/api/assistant/chat");
 }
}
