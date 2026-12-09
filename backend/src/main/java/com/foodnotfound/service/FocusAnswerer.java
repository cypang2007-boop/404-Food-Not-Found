package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.EnrichmentSummary;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.assistant.TurnResult;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.OutletFacts;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The assistant answering about the restaurant the student is looking at (opened from its Details): price, halal,
 * hours, reviews, where it is, rides going there, places like it, or "tell me about it". Every sentence comes from
 * our records; anything we don't have is said plainly, never guessed (no invented taste, popularity or halal).
 * Questions that are not about this place (or that name another area) return null and go to the normal assistant.
 * Getting there is left to the normal assistant too: "there" already becomes the restaurant's name.
 */
@Service
public class FocusAnswerer {
 private static final Pattern PRICE = word("price|prices|cost|costs|how much|expensive|cheap|budget|rm|harga|mahal|murah|berapa");
 private static final Pattern HALAL = word("halal|pork|lard|muslim|babi");
 private static final Pattern HOURS = word("open|opens|opening|close|closes|closed|hours|time|buka|tutup|24/7|24 hours");
 private static final Pattern REVIEWS = word("good|worth|rating|ratings|rated|review|reviews|recommend|nice|tasty|sedap|best|bad|students say");
 private static final Pattern WHERE = word("where|address|location|located|area|far|distance|dekat|mana");
 private static final Pattern RIDES = word("ride|rides|carpool|anyone going|going there|who is going|who's going|share a grab|tumpang");
 private static final Pattern MENU = word("menu|dish|dishes|serve|serves|sell|sells|food do|what to eat|what to order|signature|order");
 private static final Pattern SIMILAR = word("similar|like it|like this|alternatives|alternative|other places|nearby places|instead|places like");
 private static final Pattern ABOUT = word("tell me about|about it|about this|what is this|what's this|info|details|overview|is it good|this place|this restaurant");
 private static final Pattern CONTACT = word("phone|number|call|contact|whatsapp|telephone|tel|website|site|book|booking|reserve|reservation");
 private static final Pattern TRAVEL = word("get there|go there|going there by|how to go|how do i go|how do i get|bus|train|lrt|mrt|grab|drive|walk|directions");

 private static Pattern word(String alternatives) {
  return Pattern.compile("(?<![\\p{L}\\d])(" + alternatives.replace(" ", "\\s+") + ")(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE);
 }

 private final ReviewManager reviews;
 private final SmartService smart;
 private EnrichmentService enrichment;
 /** Member 2's menu links and phone numbers (optional: without it those answers say we don't have them). */
 @org.springframework.beans.factory.annotation.Autowired(required = false)
 public void setEnrichment(EnrichmentService e) { this.enrichment = e; }
 private OutletLinks links;
 /** Member 2's batch-approved websites and social pages (optional). */
 @org.springframework.beans.factory.annotation.Autowired(required = false)
 public void setLinks(OutletLinks l) { this.links = l; }

 public FocusAnswerer(ReviewManager reviews, SmartService smart) {
  this.reviews = reviews; this.smart = smart;
 }

 /**
  * Precondition: r is the restaurant the student was looking at (not null).
  * Postcondition: a reply from our records with follow-up chips, or null when the question is not about it.
  */
 public TurnResult answer(String text, Restaurant r, String me) {
  if (text == null || r == null) return null;
  String low = " " + text.toLowerCase(Locale.ROOT) + " ";
  if (TRAVEL.matcher(low).find() && !RIDES.matcher(low).find()) return null; // the trip planner answers this
  String named = AreaDirectory.findInText(text);
  String here = SmartService.areaOf(r);
  if (named != null && (here == null || !AreaDirectory.sameArea(named, here))) return null; // about somewhere else
  String name = r.getName() == null ? "This restaurant" : r.getName();

  StringBuilder b = new StringBuilder();
  int topics = 0;
  boolean about = ABOUT.matcher(low).find();
  if (about) { b.append(overview(r, name)); topics++; }
  if (!about && PRICE.matcher(low).find()) { line(b, price(r, name)); topics++; }
  if (!about && HALAL.matcher(low).find()) { line(b, halal(r, name)); topics++; }
  if (HOURS.matcher(low).find()) { line(b, hours(r, name)); topics++; }
  if (!about && REVIEWS.matcher(low).find()) { line(b, reviewsLine(r, name)); topics++; }
  if (!about && WHERE.matcher(low).find()) { line(b, where(r, name)); topics++; }
  if (RIDES.matcher(low).find()) { line(b, rides(r, name, me)); topics++; }
  if (MENU.matcher(low).find()) { line(b, menu(r, name)); topics++; }
  if (!about && CONTACT.matcher(low).find()) { line(b, contact(r, name)); topics++; }
  if (SIMILAR.matcher(low).find()) { line(b, similar(r, name, me)); topics++; }
  if (topics == 0) return null;

  TurnResult t = new TurnResult();
  t.reply = b.toString().trim();
  t.intent = "restaurant_focus";
  t.suggestions = new String[]{"How do I get there?", "Any rides going there?", "Places like it nearby", "What do students say?"};
  return t;
 }

 private String overview(Restaurant r, String name) {
  StringBuilder b = new StringBuilder("**" + name + "**");
  if (r.getCuisine() != null && !r.getCuisine().isBlank()) b.append(", ").append(r.getCuisine());
  b.append(".\n");
  line(b, price(r, name));
  line(b, halal(r, name));
  line(b, where(r, name));
  line(b, reviewsLine(r, name));
  String h = r.getDatasetDetails() == null ? null : r.getDatasetDetails().openingHours();
  if (h != null && !h.isBlank()) line(b, "Hours (OpenStreetMap): " + h + ".");
  EnrichmentSummary e = facts(r);
  String phone = OutletFacts.phone(e), menu = OutletFacts.menu(e);
  if (phone != null) line(b, "Phone: [" + phone + "](tel:" + phone.replaceAll("[^\\d+]", "") + ")");
  if (menu != null) line(b, "Menu: [open the menu](" + menu + ")");
  return b.toString();
 }

 static String price(Restaurant r, String name) {
  Double lo = r.getMinPriceRM(), hi = r.getMaxPriceRM();
  if (hi != null && hi > 0) {
   String basis = r.getDatasetDetails() == null ? null : r.getDatasetDetails().priceBasis();
   return "Price: RM " + money(lo != null && lo > 0 ? lo : hi) + (lo != null && lo > 0 && !lo.equals(hi) ? "–" + money(hi) : "")
    + (basis != null && !basis.isBlank() ? " (" + basis.toLowerCase(Locale.ROOT).replace('_', ' ') + ")" : "") + ".";
  }
  if (r.getPriceLevel() > 0) return "Price: about RM " + money(r.getPriceLevel()) + ".";
  return "We don't have " + name + "'s prices yet.";
 }

 static String halal(Restaurant r, String name) {
  String basis = r.getHalalBasis() == null ? "" : r.getHalalBasis(); // Member 2's evidence: CERTIFIED, INDICATED, NON_HALAL or OSM_TAG
  if ("HALAL".equals(r.getHalal()) && "CERTIFIED".equals(basis))
   return "Halal: certified (JAKIM halal certificate in our records). Certificates can lapse, so check the sign at the shop.";
  if ("HALAL".equals(r.getHalal()) && "INDICATED".equals(basis))
   return "Halal: indicated (listed or shown as halal), but we have no certificate number. Please check at the shop.";
  if ("HALAL".equals(r.getHalal())) return "Halal: tagged halal on OpenStreetMap (a community tag, not a certificate).";
  if ("NOT_HALAL".equals(r.getHalal()) && "NON_HALAL".equals(basis)) return "Halal: not halal, from the shop's own information.";
  if ("NOT_HALAL".equals(r.getHalal())) return "Halal: tagged not halal on OpenStreetMap.";
  return "Halal: no information in our data. Please check with " + name + " before you go.";
 }

 static String hours(Restaurant r, String name) {
  String h = r.getDatasetDetails() == null ? null : r.getDatasetDetails().openingHours();
  if (h != null && !h.isBlank()) return "Hours (from OpenStreetMap, may be out of date): " + h + ".";
  return name + "'s opening hours aren't in our data. When Google has them, they're in Details.";
 }

 private String reviewsLine(Restaurant r, String name) {
  Review[] rs = reviews == null ? new Review[0] : reviews.getByRestaurant(r.getId());
  if (rs == null || rs.length == 0) return "No student reviews of " + name + " yet. Google's rating, when there is one, is in Details.";
  double sum = 0;
  for (Review rv : rs) sum += rv.getStarRating();
  return "Students rate it " + (Math.round(sum / rs.length * 10) / 10.0) + "★ (" + rs.length + (rs.length == 1 ? " review" : " reviews") + " in this app).";
 }

 static String where(Restaurant r, String name) {
  StringBuilder b = new StringBuilder();
  if (r.getAddress() != null && !r.getAddress().isBlank()) b.append(r.getAddress());
  else if (r.getZoneName() != null) b.append("around ").append(r.getZoneName()).append(" (approx. area)");
  Double km = r.getDistanceKm();
  if (km != null) b.append(b.length() > 0 ? ", " : "").append(Math.round(km * 10) / 10.0).append(" km from UM");
  return b.length() == 0 ? "We don't have " + name + "'s address; Open in Google Maps in Details shows it." : "Where: " + b + ".";
 }

 private String rides(Restaurant r, String name, String me) {
  String area = SmartService.areaOf(r);
  if (area == null) return "I can't tell which ride area " + name + " is in, so I can't match rides. Rides here in Details shows rides to its block.";
  int n = smart.ridesSoonCount(me, r);
  return n == 0 ? "No rides to " + area + " in the next 6 hours yet. You can start one from Rides, and others going that way can join."
   : n + (n == 1 ? " ride goes" : " rides go") + " to " + area + " in the next 6 hours. Rides here in Details shows them.";
 }

 private String similar(Restaurant r, String name, String me) {
  SmartService.Pick[] picks = smart.alsoLike(me, r.getId(), 3);
  if (picks.length == 0) return "I couldn't find places like " + name + " within a short walk.";
  StringBuilder b = new StringBuilder("Places like " + name + " nearby:");
  for (int i = 0; i < picks.length; i++)
   b.append("\n").append(i + 1).append(". ").append(picks[i].restaurant().getName()).append(" (").append(String.join(", ", picks[i].reasons())).append(")");
  return b.toString();
 }

 private EnrichmentSummary facts(Restaurant r) {
  try { return enrichment == null ? null : enrichment.enrichmentFor(r.getId()); } catch (RuntimeException e) { return null; }
 }

 private String menu(Restaurant r, String name) {
  String url = OutletFacts.menu(facts(r));
  return url != null ? "Here's " + name + "'s menu: [open the menu](" + url + "). Prices on it may have changed."
   : name + "'s menu isn't in our data yet. If Google has photos of it, they're in Details.";
 }

 private String contact(Restaurant r, String name) {
  String phone = OutletFacts.phone(facts(r)), site = OutletFacts.website(r);
  boolean matched = false; // a link from Member 2's batch-approved lists (not checked one by one)
  if (site == null && links != null) { site = links.website(r.getId()); matched = site != null; }
  String[] social = links == null ? new String[0] : links.social(r.getId());
  matched = matched || social.length > 0;
  if (phone == null && site == null && social.length == 0) return "We don't have a phone number or website for " + name + " yet. Details may show Google's.";
  StringBuilder b = new StringBuilder(name + ":");
  String sep = " ";
  if (phone != null) { b.append(sep).append("phone [").append(phone).append("](tel:").append(phone.replaceAll("[^\\d+]", "")).append(")"); sep = ", "; }
  if (site != null) { b.append(sep).append("[website](").append(site).append(")"); sep = ", "; }
  for (String u : social) {
   String low = u.toLowerCase();
   String label = low.contains("instagram.com") ? "Instagram" : low.contains("facebook.com") || low.contains("fb.com") ? "Facebook" : "social page";
   b.append(sep).append("[").append(label).append("](").append(u).append(")");
   sep = ", ";
  }
  b.append(".");
  if (matched) b.append(" Some links were matched automatically from open data, not checked one by one.");
  return b.toString();
 }

 private static void line(StringBuilder b, String s) { if (s != null && !s.isBlank()) b.append(s).append("\n"); }
 private static String money(double d) { return d == Math.floor(d) ? String.valueOf((long) d) : String.valueOf(Math.round(d * 100) / 100.0); }
}
