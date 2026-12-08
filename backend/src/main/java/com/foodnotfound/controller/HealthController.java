package com.foodnotfound.controller;
import org.springframework.web.bind.annotation.*;
/**
 * Liveness plus the API version. The web page checks apiVersion at startup and tells the user to
 * restart an older server, instead of failing later with "No such endpoint".
 * Raise API_VERSION (and REQUIRED_API_VERSION in frontend/js/core.js) whenever the page needs a new endpoint or field.
 */
@RestController
@RequestMapping("/api")
public class HealthController {
 /** 2 = /restaurants/search with area; 3 = halal filter, catalog routes, GTFS transport. */
 public static final int API_VERSION = 4;
 public record Health(String status, String application, int apiVersion) {}
 @GetMapping("/health") public Health health() {
  return new Health("ok", "404 Food Not Found", API_VERSION);
 }
}
