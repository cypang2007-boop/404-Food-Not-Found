package com.foodnotfound.util;

import com.foodnotfound.model.EnrichmentSummary;
import com.foodnotfound.model.Restaurant;

/**
 * Reads an outlet's phone, menu link, website and opening hours from Member 2's dataset and enrichment block,
 * the same way for restaurant cards and for the assistant. A missing or non-web value is null, never guessed.
 */
public final class OutletFacts {
 private OutletFacts() { }

 /** First phone number in the enrichment contacts, or null. */
 public static String phone(EnrichmentSummary e) {
  if (e == null || e.getContacts() == null) return null;
  for (EnrichmentSummary.ContactBlock c : e.getContacts())
   if (c != null && "PHONE".equals(c.type) && c.value != null && !c.value.isBlank()) return c.value.trim();
  return null;
 }

 /** The official menu link, else the first linked menu page; only http(s) links. */
 public static String menu(EnrichmentSummary e) {
  if (e == null || e.getMenu() == null) return null;
  EnrichmentSummary.MenuBlock m = e.getMenu();
  if (web(m.officialUrl) != null) return m.officialUrl.trim();
  if (m.pages != null) for (EnrichmentSummary.PageBlock p : m.pages) if (p != null && web(p.url) != null) return p.url.trim();
  return null;
 }

 public static String website(Restaurant r) {
  return r == null || r.getDatasetDetails() == null ? null : web(r.getDatasetDetails().website());
 }

 /** Opening hours as OpenStreetMap writes them ("Mo-Su 10:00-22:00"), or null. */
 public static String hours(Restaurant r) {
  String h = r == null || r.getDatasetDetails() == null ? null : r.getDatasetDetails().openingHours();
  return h == null || h.isBlank() ? null : h.trim();
 }

 /** Only http(s) links leave the server. */
 public static String web(String url) {
  if (url == null) return null;
  String u = url.trim();
  return u.startsWith("https://") || u.startsWith("http://") ? u : null;
 }
}
