package com.foodnotfound.service.assistant;

import com.foodnotfound.model.Restaurant;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The food answer's hard limits (the area asked for, never a known price above the budget) and the check that an
 * AI re-wording keeps every number and button name of the Java reply.
 */
class FoodLimitsAndRewordTest {

 private static Restaurant place(String name, String address, double price) {
  Restaurant r = new Restaurant();
  r.setName(name);
  r.setAddress(address);
  r.setPriceLevel(price);
  return r;
 }

 @Test void areaMatchesTheAddressWhateverTheSpacing() {
  Restaurant[] all = { place("A", "12 Jalan SS 2/24, Petaling Jaya", 10), place("B", "Bangsar Village", 12) };
  Restaurant[] near = FoodSpecialist.inArea(all, "ss2");
  assertEquals(1, near.length);
  assertEquals("A", near[0].getName());
 }

 @Test void aKnownPriceAboveTheBudgetIsDroppedAnUnknownOneStays() {
  Restaurant[] all = { place("Cheap", "x", 12), place("Wagyu", "x", 980), place("Unknown", "x", 0) };
  Restaurant[] ok = FoodSpecialist.withinBudget(all, 15);
  assertEquals(2, ok.length);
  assertEquals("Cheap", ok[0].getName());
  assertEquals("Unknown", ok[1].getName());
 }

 @Test void aRewordMustKeepNumbersAndButtonNames() {
  String java = "No open group to SS2 leaves around 7:00 pm. Tap “Create my own group” to start one.";
  assertNull(ReplyComposer.keptEverything(java, "Nobody's heading to SS2 around 7:00 pm yet. Tap “Create my own group” and others can join."));
  assertNotNull(ReplyComposer.keptEverything(java, "Nobody's heading to SS2 tonight. Tap “Create my own group”."), "dropped the time");
  assertNotNull(ReplyComposer.keptEverything(java, "Nobody's going at 7:00 pm. Start your own group."), "renamed the button");
 }
}
