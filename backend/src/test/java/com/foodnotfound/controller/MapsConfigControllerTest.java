package com.foodnotfound.controller;

import com.foodnotfound.service.GooglePlacesService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** Google keys live in config.properties with the other keys; placeholders never count as a key. */
class MapsConfigControllerTest {

 @Test void theBrowserKeyComesFromConfig() {
  MapsConfigController.BrowserKey k = new MapsConfigController("  AIzaTestBrowserKey ").browserKey().getBody();
  assertTrue(k.configured());
  assertEquals("AIzaTestBrowserKey", k.key());
 }

 @Test void placeholdersAreNotKeys() {
  for (String p : new String[]{null, "", "  ", "replace_me", "PUT_YOUR_DEMO_KEY_HERE"}) {
   MapsConfigController.BrowserKey k = new MapsConfigController(p).browserKey().getBody();
   assertFalse(k.configured(), String.valueOf(p));
   assertNull(k.key());
  }
 }

 @Test void member3sKeyNameIsUsedFirstWhenItHoldsARealKey() {
  assertEquals("AIzaUiKitKey", new MapsConfigController("AIzaUiKitKey", "AIzaOtherKey").browserKey().getBody().key());
  assertEquals("AIzaOtherKey", new MapsConfigController("replace", "AIzaOtherKey").browserKey().getBody().key(),
   "a placeholder under the new name doesn't hide the old one");
  assertEquals("AIzaOtherKey", new MapsConfigController("", "AIzaOtherKey").browserKey().getBody().key());
  assertFalse(new MapsConfigController("replace", "replace").browserKey().getBody().configured());
 }

 @Test void thePlacesServiceReadsTheKeyFromTheSharedConfig() {
  GooglePlacesService s = new GooglePlacesService();
  ReflectionTestUtils.setField(s, "springKey", "AIzaTestServerKey");
  s.loadKey();
  assertTrue(s.isConfigured());

  GooglePlacesService placeholder = new GooglePlacesService();
  ReflectionTestUtils.setField(placeholder, "springKey", "replace_me");
  placeholder.loadKey();
  assertEquals(System.getenv("GOOGLE_PLACES_API_KEY") != null && !System.getenv("GOOGLE_PLACES_API_KEY").isBlank(),
   placeholder.isConfigured(), "replace_me alone turns nothing on");
 }
}
