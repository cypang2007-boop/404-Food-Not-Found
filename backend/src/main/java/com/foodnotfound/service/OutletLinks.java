package com.foodnotfound.service;

import com.foodnotfound.util.OutletFacts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Member 2's extra links for an outlet: official websites (websites.txt), Facebook / Instagram pages
 * (social_pages.txt) and delivery pages (delivery_references.txt). Read-only: these files are Member 2's and are
 * never written here. They were approved as a batch, not checked one by one, so cards say so.
 * Delivery pages are links only: no delivery-platform price is ever read or shown.
 */
@Service
public class OutletLinks {
 /** One link row: restaurantId|url|linkCategory|source|checkedAt|branchEvidence|approvalStatement. */
 public record Link(String restaurantId, String url) {}

 private static final int MAX_ROWS = 5000;
 private final Link[] websites, socials, deliveries;
 private final int websiteCount, socialCount, deliveryCount;

 public OutletLinks(@Value("${app.data-dir:../data}") String dataDir) {
  Path dir = Paths.get(dataDir);
  websites = new Link[MAX_ROWS]; websiteCount = load(dir.resolve("websites.txt"), websites);
  socials = new Link[MAX_ROWS]; socialCount = load(dir.resolve("social_pages.txt"), socials);
  deliveries = new Link[MAX_ROWS]; deliveryCount = load(dir.resolve("delivery_references.txt"), deliveries);
 }

 /**
  * Precondition: target is an empty array.
  * Postcondition: returns how many valid rows (ID + http(s) URL) were read; a missing file reads as 0.
  */
 static int load(Path file, Link[] target) {
  if (!Files.isRegularFile(file)) return 0;
  String[] lines;
  try { lines = com.foodnotfound.util.FileStore.readLines(file); } catch (RuntimeException e) { return 0; } // unreadable: no links, not an error
  int n = 0;
  for (String line : lines) {
   if (n >= target.length) break;
   if (line.isBlank() || line.startsWith("#") || line.startsWith("restaurantId|")) continue;
   String[] f = line.split("\\|", -1);
   if (f.length < 2 || !f[0].matches("R\\d{5}")) continue;
   String url = OutletFacts.web(f[1]);
   if (url != null) target[n++] = new Link(f[0], url);
  }
  return n;
 }

 /** The batch-approved official website, or null. */
 public String website(String restaurantId) {
  for (int i = 0; i < websiteCount; i++) if (websites[i].restaurantId().equals(restaurantId)) return websites[i].url();
  return null;
 }

 /** At most one Facebook and one Instagram page (other social links: the first one), never more than two. */
 public String[] social(String restaurantId) {
  String facebook = null, instagram = null, other = null;
  for (int i = 0; i < socialCount; i++) {
   if (!socials[i].restaurantId().equals(restaurantId)) continue;
   String u = socials[i].url(), host = u.toLowerCase();
   if (host.contains("facebook.com") || host.contains("fb.com")) { if (facebook == null) facebook = u; }
   else if (host.contains("instagram.com")) { if (instagram == null) instagram = u; }
   else if (other == null) other = u;
  }
  String[] out = new String[2];
  int n = 0;
  if (facebook != null) out[n++] = facebook;
  if (instagram != null) out[n++] = instagram;
  if (n < 2 && other != null) out[n++] = other;
  return java.util.Arrays.copyOf(out, n);
 }

 /** The first delivery page (e.g. foodpanda), or null. A link only: prices there are never used. */
 public String delivery(String restaurantId) {
  for (int i = 0; i < deliveryCount; i++) if (deliveries[i].restaurantId().equals(restaurantId)) return deliveries[i].url();
  return null;
 }
}
