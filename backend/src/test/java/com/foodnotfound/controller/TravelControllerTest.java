package com.foodnotfound.controller;

import com.foodnotfound.exception.RestaurantNotFoundException;
import com.foodnotfound.model.FareEstimate;
import com.foodnotfound.model.Restaurant;
import com.foodnotfound.service.*;
import com.foodnotfound.util.TimeUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** "Getting there" in restaurant Details: the Plan page's engine, leaving now, no AI. */
class TravelControllerTest {
 @TempDir Path dir;
 static final ZoneId KL = ZoneId.of("Asia/Kuala_Lumpur");
 TravelController controller;
 RestaurantManager restaurants;

 @BeforeEach void setUp() {
  TimeUtil.useClock(Clock.fixed(LocalDateTime.of(2026, 12, 6, 12, 7, 42).atZone(KL).toInstant(), KL));
  restaurants = new RestaurantManager();
  DropoffDirectory dropoffs = new DropoffDirectory(restaurants.getAll());
  TravelPlanner planner = new TravelPlanner(new TransportationManager(), null, dropoffs, FareEstimate.Rates.DEFAULT);
  CarpoolManager carpools = new CarpoolManager(30, dir.toString());
  carpools.load();
  AuthManager auth = new AuthManager(dir.toString());
  auth.load();
  controller = new TravelController(restaurants, planner, carpools, auth);
 }
 @AfterEach void reset() { TimeUtil.resetClock(); }

 @Test void aRestaurantGetsItsWaysThereLeavingNow() {
  Restaurant r = restaurants.find("R00930");
  TravelController.QuickTrip q = controller.toRestaurant("R00930", null, null);
  assertEquals("2026-12-06T12:07", q.departureDateTime(), "leaving now, to the minute (no 15-minute rule here)");
  assertNotNull(q.travel().to(), "the restaurant's own point is the destination");
  assertEquals(r.getLatitude(), q.travel().to().lat(), 1e-9);
  assertNotNull(q.travel().drive(), "drive times are part of the answer");
  assertNotNull(q.carpoolOptions());
  assertEquals(0, q.carpoolOptions().length, "no rides on an empty board");
  assertNotNull(q.summary());
 }

 @Test void aCityWideNameIsNotUsedAsTheRideArea() {
  assertNull(TravelController.narrow("Kuala Lumpur"));
  assertNull(TravelController.narrow("petaling jaya"));
  assertNull(TravelController.narrow(null));
  assertEquals("SS2", TravelController.narrow("SS2"));
 }

 @Test void anUnknownRestaurantIsA404() {
  assertThrows(RestaurantNotFoundException.class, () -> controller.toRestaurant("R99999", null, null));
  assertThrows(RestaurantNotFoundException.class, () -> controller.toRestaurant(" ", null, null));
  assertEquals(404, controller.notFound(new RestaurantNotFoundException("R99999")).getStatusCode().value());
 }
 @Test void detailsCanPlanForALaterTime() {
  TravelController.QuickTrip q = controller.toRestaurant("R00930", "2026-12-07T08:00", null);
  assertEquals("2026-12-07T08:00", q.departureDateTime(), "tomorrow morning, as asked");
  assertThrows(IllegalArgumentException.class, () -> controller.toRestaurant("R00930", "2026-12-05T08:00", null), "not in the past");
  assertThrows(IllegalArgumentException.class, () -> controller.toRestaurant("R00930", "2026-12-20T08:00", null), "at most 7 days ahead");
  assertThrows(IllegalArgumentException.class, () -> controller.toRestaurant("R00930", "tomorrow", null), "a real date-time");
 }
}
