package com.foodnotfound.service;

import com.foodnotfound.model.Restaurant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Admin decisions survive a restart; a hidden place leaves search at once and comes back when shown. */
class ModerationDeskTest {
 @TempDir Path dir;

 @Test void sanctionsNoticesAndHiddenPlacesReloadFromFile() {
  ModerationDesk d = new ModerationDesk(dir.toString());
  d.sanction("26079999", "26070002", ModerationDesk.MUTE, 7, "RP-1");
  d.notify("26070002", "note one");
  d.hide("26079999", "R9", "closed for good");
  d.decide("26079999", "RP-1", "mute", "");
  ModerationDesk again = new ModerationDesk(dir.toString());
  assertNotNull(again.activeUntil("26070002", ModerationDesk.MUTE));
  assertNull(again.activeUntil("26070002", ModerationDesk.SUSPEND));
  assertEquals(1, again.noticesFor("26070002").length);
  assertTrue(again.isHidden("R9"));
  assertEquals("mute", again.decisionOf("RP-1").action());
  assertTrue(again.lift("26079999", "26070002", ModerationDesk.MUTE));
  assertNull(new ModerationDesk(dir.toString()).activeUntil("26070002", ModerationDesk.MUTE));
  assertThrows(IllegalArgumentException.class, () -> again.sanction("a", "26070002", ModerationDesk.MUTE, 0, null));
 }

 @Test void hiddenPlaceLeavesSearchButDetailsStillOpen() {
  Restaurant a = SmartServiceTest.place("R1", "Kedai A", "Malay", 8, 3.11, 101.65, null);
  Restaurant b = SmartServiceTest.place("R2", "Kedai B", "Malay", 9, 3.11, 101.65, null);
  RestaurantManager m = new RestaurantManager(new Restaurant[]{a, b});
  ModerationDesk d = new ModerationDesk(dir.toString());
  m.setDesk(d);
  d.hide("26079999", "R1", "closed");
  assertEquals(1, m.getAll().length);
  assertNotNull(m.getById("R1"), "saved places and old links still open");
  d.show("26079999", "R1");
  assertEquals(2, m.getAll().length);
 }

 @Test void deletedAccountLosesItsNotes() {
  ModerationDesk d = new ModerationDesk(dir.toString());
  d.notify("26070002", "a"); d.notify("26070003", "b");
  d.forget("26070002");
  assertEquals(0, new ModerationDesk(dir.toString()).noticesFor("26070002").length);
  assertEquals(1, d.noticesFor("26070003").length);
 }
}
