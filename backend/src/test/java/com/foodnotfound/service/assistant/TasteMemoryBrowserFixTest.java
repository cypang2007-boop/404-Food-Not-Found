package com.foodnotfound.service.assistant;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Two problems found when clicking through "Remember my tastes" in Chrome (29 Nov). */
class TasteMemoryBrowserFixTest {

 @Test void chatFillerWordsAreNotSavedIntoTheNote() {
  assertEquals("I'm vegetarian", TasteMemory.memorableNote("btw I'm vegetarian"));
  assertEquals("i don't eat beef", TasteMemory.memorableNote("oh also, i don't eat beef")); // rest kept verbatim
  assertEquals("I love spicy food", TasteMemory.memorableNote("I love spicy food")); // unchanged
 }

 @Test void aiMayNotClaimItSavedAMemoryBeforeTheStudentPressesRemember() {
  String data = "Student said: I'm vegetarian";
  assertNotNull(ReplyComposer.gate("Got it — noted that you're vegetarian.", data, null, false));
  assertNotNull(ReplyComposer.gate("I've saved that for next time!", data, null, false));
  assertNotNull(ReplyComposer.gate("I'll remember you're vegetarian.", data, null, false));
  assertNull(ReplyComposer.gate("You said you're vegetarian — tap Remember this if you want me to keep it.", data, null, false));
 }
}
