package com.foodnotfound.model;
import com.foodnotfound.util.AreaDirectory;
import com.foodnotfound.util.JsonText;

/**
 * v3 "≈ RM x each" on ride cards (M4_PRODUCT_DIRECTION decision 3). ALWAYS an estimate: the distance is an
 * approximation from AreaDirectory.kmFromUM and the rates are config (rides.grab.*), never a live Grab price.
 * total = base + km × perKm (min / max), rounded to whole RM. Per person rounds UP to RM 0.50 so nobody is
 * promised less than they'll really pay.
 *   sharedBy / perPerson*  = the full group (capacity) — what a joiner can expect.
 *   nowSharedBy / nowPerPerson* = the members already in it — what it costs if it left right now.
 * Null (no estimate at all) when the area's distance is unknown.
 */
public record FareEstimate(double km, int totalMin, int totalMax, double perPersonMin, double perPersonMax, int sharedBy,
                           String label, int nowSharedBy, double nowPerPersonMin, double nowPerPersonMax, String nowLabel) {

 /** Rates from config; one instance lives in CarpoolManager. */
 public record Rates(double base, double perKmMin, double perKmMax) {
  public static final Rates DEFAULT = new Rates(5, 1.0, 1.6);
 }

 /** The estimate for a trip to `area` shared by `capacity` (full) and `members` (now); null when the area's km is unknown. */
 public static FareEstimate of(String area, int capacity, int members, Rates rates) {
  Double km = AreaDirectory.kmFromUM(area);
  return km==null ? null : ofKm(km, capacity, members, rates);
 }

 /** The same estimate from a known road distance (e.g. KL Gate → the restaurant's 300 m cluster). */
 public static FareEstimate ofKm(double km, int capacity, int members, Rates rates) {
  if(rates==null) return null;
  int min = (int)Math.round(rates.base()+km*rates.perKmMin());
  int max = (int)Math.round(rates.base()+km*rates.perKmMax());
  if(max<min) max = min; // a mis-typed config (max < min) must not produce "RM 9–7"
  int full = Math.max(capacity, 1), now = Math.max(members, 1);
  double pMin = upToHalf((double)min/full), pMax = upToHalf((double)max/full);
  double nMin = upToHalf((double)min/now), nMax = upToHalf((double)max/now);
  return new FareEstimate(km, min, max, pMin, pMax, full, label(pMin, pMax, full, false),
   now, nMin, nMax, label(nMin, nMax, now, true));
 }

 /** "≈ RM 3–4 each if 3 share (estimate)"; one rider → "≈ RM 9–12 if you ride alone (estimate)". */
 static String label(double lo, double hi, int n, boolean now) {
  String range = lo==hi ? money(lo) : money(lo)+"–"+money(hi);
  if(n<=1) return "≈ RM "+range+(now ? " if it left now with just 1 rider" : " if you ride alone")+" (estimate)";
  return "≈ RM "+range+" each "+(now ? "if it left now with "+n : "if "+n+" share")+" (estimate)";
 }

 /** 3 → "3", 3.5 → "3.50". */
 public static String money(double v) {
  return v==Math.floor(v) ? String.valueOf((long)v) : String.format(java.util.Locale.ROOT, "%.2f", v);
 }

 /** Rounds up to the next RM 0.50 (3.01 → 3.50, 3.50 → 3.50). */
 static double upToHalf(double v) { return Math.ceil(v*2-1e-9)/2.0; }

 /** #97 hand-written JSON (used inside the MATCHES_EXIST error body). */
 public JsonText.Obj toJson() {
  return new JsonText.Obj().put("km", km).put("totalMin", totalMin).put("totalMax", totalMax)
   .put("perPersonMin", perPersonMin).put("perPersonMax", perPersonMax).put("sharedBy", sharedBy).put("label", label)
   .put("nowSharedBy", nowSharedBy).put("nowPerPersonMin", nowPerPersonMin).put("nowPerPersonMax", nowPerPersonMax).put("nowLabel", nowLabel);
 }
}
