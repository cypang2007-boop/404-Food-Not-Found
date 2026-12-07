package com.foodnotfound.controller;

import com.foodnotfound.util.CapturingMailer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Card facts for a page of results in one call, read from Member 2's dataset and enrichment files. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class RestaurantFactsApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) { r.add("carpool.data.dir", () -> dataDir.toString()); }

 @Autowired MockMvc mvc;

 @Test void phoneAndMenuComeBackForAPageOfCards() throws Exception {
  mvc.perform(post("/api/restaurants/facts").contentType(MediaType.APPLICATION_JSON)
    .content("{\"ids\":[\"R01091\",\"R00613\",\"NOPE\"]}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.length()").value(2))
   .andExpect(jsonPath("$[0].id").value("R01091"))
   .andExpect(jsonPath("$[0].phone").value(startsWith("+60")))
   .andExpect(jsonPath("$[1].menuUrl").value(startsWith("https://")));
 }

 /** "Ask the assistant" from Details uses the same facts: the menu link and phone, not "not in our data". */
 @Test void assistantAnswersMenuAndPhoneFromTheSameFacts() throws Exception {
  mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON)
    .content("{\"text\":\"what's on the menu\",\"restaurantId\":\"R00613\",\"userId\":\"t1\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.reply").value(containsString("[open the menu](https://")));
  mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON)
    .content("{\"text\":\"what's their phone number\",\"restaurantId\":\"R01091\",\"userId\":\"t1\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.reply").value(containsString("(tel:+60")));
 }

 @Test void tooManyAtOnceIsRefused() throws Exception {
  StringBuilder ids = new StringBuilder();
  for (int i = 0; i < 61; i++) ids.append(i == 0 ? "" : ",").append("\"R").append(i).append("\"");
  mvc.perform(post("/api/restaurants/facts").contentType(MediaType.APPLICATION_JSON).content("{\"ids\":[" + ids + "]}"))
   .andExpect(status().isBadRequest());
 }
}
