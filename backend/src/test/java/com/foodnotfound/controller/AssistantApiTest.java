package com.foodnotfound.controller;

import com.foodnotfound.model.Restaurant;
import com.foodnotfound.model.Review;
import com.foodnotfound.service.RestaurantManager;
import com.foodnotfound.service.ReviewManager;
import com.foodnotfound.util.TimeUtil;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import com.foodnotfound.util.CapturingMailer;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Path;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Contract §5 over HTTP. The AI key is forced empty, so no test ever calls the real AI. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class AssistantApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) {
  r.add("carpool.data.dir", () -> dataDir.toString());
  r.add("ai.api.key", () -> "");
 }
 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;
 @Autowired RestaurantManager restaurants;
 @Autowired ReviewManager reviews;

 /** #18 accounts are created through the emailed code (captured by CapturingMailer, never really sent). */
 private String login(String id) throws Exception { return TestAuth.signIn(mvc, mailer, id); }
 private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
  b = b.contentType(MediaType.APPLICATION_JSON).content(body);
  return token==null ? b : b.header("Authorization", token);
 }
 private static String at(int days, int hour) { return TimeUtil.minutes(TimeUtil.now().plusDays(days).withHour(hour).withMinute(0)); }

 @Test void p7_chatWorksForGuestsAndSessionsCannotBeHijacked() throws Exception {
  String a = login("26020001"), b = login("26020002");
  String body = mvc.perform(json(post("/api/assistant/chat"), a, "{\"text\":\"ride to SS2 tomorrow 7pm\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.sessionId", matchesPattern("AS-[0-9a-f]{16}")))
   .andExpect(jsonPath("$.slots[0][0]").value("destination"))
   .andReturn().getResponse().getContentAsString();
  String sid = JsonPath.read(body, "$.sessionId");
  mvc.perform(json(post("/api/assistant/chat"), b, "{\"sessionId\":\""+sid+"\",\"text\":\"what about 8pm\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.sessionId", not(sid)))
   .andExpect(jsonPath("$.slots[*][0]", not(hasItem("destination"))));
  mvc.perform(json(post("/api/assistant/chat"), null, "{\"text\":\"hi\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.intent").value("greeting"));
  mvc.perform(json(post("/api/assistant/chat"), a, "{\"text\":\"hi\",\"userId\":\"26020002\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOU"));
  mvc.perform(json(post("/api/assistant/chat"), null, "{\"text\":\"  \"}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
  mvc.perform(json(post("/api/assistant/reset"), a, "{}"))
   .andExpect(status().isOk()).andExpect(content().string(matchesPattern("AS-[0-9a-f]{16}")));
 }

 @Test void p13_tasteNotesNeedTheTokenAndOwnDataOnly() throws Exception {
  String a = login("26020011"), b = login("26020012");
  mvc.perform(get("/api/ai/preferences")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
  mvc.perform(json(post("/api/ai/preferences"), null, "{\"text\":\"Spicy\"}")).andExpect(status().isUnauthorized());
  mvc.perform(json(post("/api/ai/preferences/preview"), null, "{\"text\":\"Spicy\"}")).andExpect(status().isUnauthorized());
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"userId\":\"26020099\",\"text\":\"Spicy\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOU"));
  mvc.perform(get("/api/ai/preferences").param("userId", "26020012").header("Authorization", a))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOU"));
  String saved = mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"I love spicy food\"}"))
   .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  String id = JsonPath.read(saved, "$.note.id");
  // another student can't see, edit or remove it
  mvc.perform(get("/api/ai/preferences").header("Authorization", b)).andExpect(status().isOk()).andExpect(jsonPath("$.notes", hasSize(0)));
  mvc.perform(json(patch("/api/ai/preferences/"+id), b, "{\"text\":\"hacked\"}")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NO_NOTE"));
  mvc.perform(delete("/api/ai/preferences/"+id).header("Authorization", b)).andExpect(status().isNotFound());
 }

 @Test void tasteNotesPreviewSaveEditDeleteAndSummary() throws Exception {
  String a = login("26020013");
  mvc.perform(json(post("/api/ai/preferences/preview"), a, "{\"text\":\"I love spicy food but no seafood\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.tags[0].kind").value("like")).andExpect(jsonPath("$.tags[0].value").value("flavour:spicy"))
   .andExpect(jsonPath("$.tags[0].label").value("🌶 likes spicy")).andExpect(jsonPath("$.tags[0].source").value("rule"))
   .andExpect(jsonPath("$.tags[1].label").value("🚫 avoids seafood"))
   .andExpect(jsonPath("$.message", startsWith("We understood")));
  mvc.perform(get("/api/ai/preferences").header("Authorization", a)).andExpect(jsonPath("$.notes", hasSize(0)));
  mvc.perform(json(post("/api/ai/preferences/preview"), a, "{\"text\":\"asdfgh\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.tags", hasSize(0))).andExpect(jsonPath("$.message", containsString("keep this as a note")));
  String first = mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"I can't take spicy food\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.note.text").value("I can't take spicy food"))
   .andExpect(jsonPath("$.note.tags[0].value").value("spicy")).andReturn().getResponse().getContentAsString();
  String oldId = JsonPath.read(first, "$.note.id");
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"I love spicy food\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.conflicts[0]").value("This replaces your older note “I can't take spicy food” for spice."))
   .andExpect(jsonPath("$.notes", hasSize(2)))
   .andExpect(jsonPath("$.summary.likes[0]").value("🌶 likes spicy"))
   .andExpect(jsonPath("$.summary.avoids", hasSize(0)));
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"asdfgh\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.note.tags", hasSize(0))).andExpect(jsonPath("$.summary.otherNotes[0]").value("asdfgh"));
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"cheap\"}"))
   .andExpect(jsonPath("$.summary.maxBudget").value(15)).andExpect(jsonPath("$.summary.budgetLabel").value("💰 up to RM15 (from 'cheap')"));
  mvc.perform(json(patch("/api/ai/preferences/"+oldId), a, "{\"text\":\"halal only\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.note.id").value(oldId)).andExpect(jsonPath("$.note.tags[0].value").value("halal"))
   .andExpect(jsonPath("$.summary.diet[0]").value("✅ halal only"));
  mvc.perform(delete("/api/ai/preferences/"+oldId).header("Authorization", a))
   .andExpect(status().isOk()).andExpect(jsonPath("$.removed[0].text").value("halal only")).andExpect(jsonPath("$.notes", hasSize(3)));
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"   \"}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("BAD_REQUEST"));
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\""+"x".repeat(201)+"\"}")).andExpect(status().isBadRequest());
 }

 @Test void oldKeyValueClientsStillWork() throws Exception {
  String a = login("26020014");
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"key\":\"cuisine\",\"value\":\"sushi\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.note.text").value("Japanese food"))
   .andExpect(jsonPath("$.note.tags[0].value").value("cuisine:Japanese"));
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"key\":\"maxBudget\",\"value\":\"0\"}")).andExpect(status().isBadRequest());
  Restaurant r = new Restaurant(); r.setId("rest-fav"); r.setName("Kedai Makan Ali");
  restaurants.add(r);
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"key\":\"favouriteRestaurantId\",\"value\":\"rest-fav\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.note.text").value("Favourite restaurant: Kedai Makan Ali"))
   .andExpect(jsonPath("$.note.tags[0].kind").value("fav")).andExpect(jsonPath("$.summary.favourites[0]").value("★ favourite: Kedai Makan Ali"));
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"Favourite restaurant: Kedai Makan Ali\",\"restaurantId\":\"rest-fav\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.duplicate").value(true));
  mvc.perform(delete("/api/ai/preferences").param("key", "cuisine").header("Authorization", a))
   .andExpect(status().isOk()).andExpect(jsonPath("$.removed", hasSize(1))).andExpect(jsonPath("$.notes", hasSize(1)));
  mvc.perform(delete("/api/ai/preferences").param("key", "cuisine").header("Authorization", a))
   .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NO_PREFERENCE"));
 }

 @Test void thirtyNotesThen409() throws Exception {
  String a = login("26020015");
  for(int i=0;i<30;i++) mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"note "+i+"\"}")).andExpect(status().isOk());
  mvc.perform(json(post("/api/ai/preferences"), a, "{\"text\":\"one more\"}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOO_MANY_NOTES"));
 }

 @Test void chatOffersRememberThisAndNeverSaves() throws Exception {
  String a = login("26020016");
  mvc.perform(json(post("/api/assistant/chat"), a, "{\"text\":\"I'm vegetarian\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.actions[?(@.type=='save_pref')].value", hasItem("I'm vegetarian")))
   .andExpect(jsonPath("$.actions[?(@.type=='save_pref')].label", hasItem("Remember this")));
  mvc.perform(get("/api/ai/preferences").header("Authorization", a)).andExpect(jsonPath("$.notes", hasSize(0)));
 }

 @Test void p10_p69_p70_p71_outingPlanValidatesAndLabels() throws Exception {
  mvc.perform(json(post("/api/ai/outing-plan"), null, "{\"destinationArea\":\"SS2\",\"departureDateTime\":\"2020-01-01T19:00\"}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", containsString("15 minutes")));
  mvc.perform(json(post("/api/ai/outing-plan"), null, "{\"departureDateTime\":\""+at(2,19)+"\"}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", containsString("Destination is required")));
  mvc.perform(json(post("/api/ai/outing-plan"), null,
    "{\"destinationArea\":\"Mid Valley Megamall\",\"restaurantName\":\"Mid Valley Megamall\",\"departureDateTime\":\""+at(2,19)+"\",\"origin\":\"KK8\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.destinationArea").value("Mid Valley"))
   .andExpect(jsonPath("$.departureLabel", endsWith("7:00 pm")))
   .andExpect(jsonPath("$.transportUrl", containsString("origin=KK8")))
   .andExpect(jsonPath("$.aiResult.manualFallback").value(true));
 }

 @Test void mallOutingUsesCatalogPointAndExactRideDestination() throws Exception {
  String request = "{\"mallId\":\"mid-valley\",\"destinationArea\":\"Bangsar\",\"departureDateTime\":\""+at(2,19)+"\"}";
  mvc.perform(json(post("/api/ai/outing-plan"), null, request))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.destinationArea").value("Mid Valley Megamall (Mall)"))
   .andExpect(jsonPath("$.travel.to.name").value("Mid Valley Megamall"))
   .andExpect(jsonPath("$.travel.to.lat").value(3.117656))
   .andExpect(jsonPath("$.travel.to.lon").value(101.677294))
   .andExpect(jsonPath("$.transportUrl", containsString("destination=3.117656%2C101.677294&")))
   .andExpect(jsonPath("$.summary").isNotEmpty());
  mvc.perform(json(post("/api/ai/outing-plan"), null, request.replace("mid-valley", "unknown")))
   .andExpect(status().isBadRequest());
 }

 @Test void p78_interpretCarpoolExistsAndNeverCreates() throws Exception {
  mvc.perform(json(post("/api/ai/interpret-carpool"), null, "{\"text\":\"from KK8 to SS2 next friday 7pm, can leave 15 minutes later, 3 of us\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.ok").value(true))
   .andExpect(jsonPath("$.destinationArea").value("SS2"))
   .andExpect(jsonPath("$.pickupPoint").value("KK8"))
   .andExpect(jsonPath("$.preferredGroupSize").value(3))
   .andExpect(jsonPath("$.flexAfterMinutes").value(15))
   .andExpect(jsonPath("$.departureDateTime", endsWith("T19:00")))
   .andExpect(jsonPath("$.manualFallback").value(false))
   .andExpect(jsonPath("$.assumptions").isArray());
  mvc.perform(json(post("/api/ai/interpret-carpool"), null, "{\"text\":\"\"}")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/carpools")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
 }

 @Test void p75_p76_moderationRulesFirstAndReviewLabel() throws Exception {
  mvc.perform(json(post("/api/ai/moderate"), null, "{\"contentType\":\"review\",\"text\":\"你是个白痴\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.flagged").value(true))
   .andExpect(jsonPath("$.reasons[0]").value("harassment")).andExpect(jsonPath("$.aiUsed").value(false));
  mvc.perform(json(post("/api/ai/moderate"), null, "{\"contentType\":\"review\",\"text\":\"Nice nasi lemak\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.flagged").value(false));
  Restaurant r = new Restaurant(); r.setId("rest-77"); r.setName("Kedai Makan Ali");
  restaurants.add(r);
  Review rv = new Review(); rv.setRestaurantId("rest-77"); rv.setUserId("26020001"); rv.setStarRating(4); rv.setComment("Tasty and cheap");
  reviews.add(rv);
  mvc.perform(get("/api/ai/restaurant/rest-77/review-summary"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.restaurantLabel").value("Kedai Makan Ali"));
 }
}
