package com.foodnotfound.controller;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The assistant knows the restaurant the student was just looking at: "there" means it. */
class AssistantScreenContextTest {
 @Test void thereAndThisPlaceBecomeTheRestaurant() {
  assertEquals("how do I get to Fatty Chong?", AssistantController.withScreenContext("how do I get there?", "Fatty Chong"));
  assertEquals("is Fatty Chong halal", AssistantController.withScreenContext("is this place halal", "Fatty Chong"));
 }
 @Test void aMessageThatNamesAPlaceIsLeftAlone() {
  assertEquals("how to go to SS2 from there", AssistantController.withScreenContext("how to go to SS2 from there", "Fatty Chong"),
   "'from there' is not about going to the restaurant");
  assertEquals("Fatty Chong there?", AssistantController.withScreenContext("Fatty Chong there?", "Fatty Chong"));
  assertEquals("hi", AssistantController.withScreenContext("hi", null));
 }
 @Test void aNameWithADollarSignIsSafe() {
  assertEquals("how to get to $5 Noodles", AssistantController.withScreenContext("how to get there", "$5 Noodles"));
 }
}
