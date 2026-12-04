package com.foodnotfound.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Gives the page the Google Maps JavaScript key (placesUiKitApiKey or GOOGLE_MAPS_API_KEY in config.properties), so the Places UI Kit
 * card loads from the same config file as every other key, without a separate maps.local.json.
 *
 * A Maps JavaScript key is always visible in the browser, by Google's design. It must therefore be a browser key
 * restricted in Google Cloud to this site's address (HTTP referrer) and to the Maps JavaScript / Places APIs.
 * Never put the server key (GOOGLE_PLACES_API_KEY) here. The key is never logged.
 */
@RestController
@RequestMapping("/api/maps")
public class MapsConfigController {
 /** configured=false and key=null when no real key is set. */
 public record BrowserKey(boolean configured, String key) {}

 private final String key;

 public MapsConfigController(@Value("${GOOGLE_MAPS_API_KEY:}") String key) {
  this(null, key);
 }

 /** Member 3's name for the same key (placesUiKitApiKey) is used first when it holds a real key, so his line can be pasted as it is. */
 @org.springframework.beans.factory.annotation.Autowired
 public MapsConfigController(@Value("${placesUiKitApiKey:}") String uiKitKey, @Value("${GOOGLE_MAPS_API_KEY:}") String key) {
  this.key = usable(uiKitKey) ? uiKitKey.trim() : usable(key) ? key.trim() : null;
 }

 /** GOOGLE_ENABLED=false hides the key too, so the page never loads Google at all. */
 private com.foodnotfound.service.GoogleGuard guard;
 @org.springframework.beans.factory.annotation.Autowired(required = false)
 public void setGuard(com.foodnotfound.service.GoogleGuard g) { this.guard = g; }

 /** GET /api/maps/browser-key. Postcondition: never cached by the browser, so a changed key is picked up. */
 @GetMapping("/browser-key")
 public ResponseEntity<BrowserKey> browserKey() {
  boolean on = key != null && (guard == null || guard.isEnabled());
  return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new BrowserKey(on, on ? key : null));
 }

 /** Blank or a placeholder ("replace", "replace_me", "PUT_YOUR_…") is not a key. */
 static boolean usable(String k) {
  if (k == null) return false;
  String t = k.trim();
  return !t.isEmpty() && !t.toLowerCase().startsWith("replace") && !t.toUpperCase().startsWith("PUT_YOUR");
 }
}
