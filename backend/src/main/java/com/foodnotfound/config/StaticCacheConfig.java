package com.foodnotfound.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.concurrent.TimeUnit;

/**
 * How long browsers may keep the web pages' files (served by this backend when hosted, e.g. on Azure):
 * <ul>
 *  <li>scripts, styles, the map library, images and data files: 30 days. Their addresses carry a version
 *      (?v=20261209-1), so a new version is a new address and is fetched at once;</li>
 *  <li>the HTML pages: always checked first ("no-cache"), so a new release shows on the next visit.</li>
 * </ul>
 * Without this, every visit asked the server again for all ~30 files. The API is not affected.
 */
@Configuration
public class StaticCacheConfig implements WebMvcConfigurer {
 /** Precondition: the pages are packed under classpath:/static/. Postcondition: the rules above are registered. */
 @Override
 public void addResourceHandlers(ResourceHandlerRegistry registry) {
  CacheControl month = CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic();
  registry.addResourceHandler("/js/**").addResourceLocations("classpath:/static/js/").setCacheControl(month);
  registry.addResourceHandler("/css/**").addResourceLocations("classpath:/static/css/").setCacheControl(month);
  registry.addResourceHandler("/vendor/**").addResourceLocations("classpath:/static/vendor/").setCacheControl(month);
  registry.addResourceHandler("/img/**").addResourceLocations("classpath:/static/img/").setCacheControl(month);
  registry.addResourceHandler("/data/**").addResourceLocations("classpath:/static/data/").setCacheControl(month);
  registry.addResourceHandler("/*.html").addResourceLocations("classpath:/static/").setCacheControl(CacheControl.noCache());
  registry.addResourceHandler("/sw.js").addResourceLocations("classpath:/static/").setCacheControl(CacheControl.noCache());
 }
}
