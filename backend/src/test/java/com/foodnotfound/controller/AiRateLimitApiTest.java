package com.foodnotfound.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AiRateLimitApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) {
  r.add("carpool.data.dir", () -> dataDir.toString());
  r.add("ai.api.key", () -> "");
  r.add("ai.rate.per-minute", () -> "2");
 }

 @Autowired MockMvc mvc;

 @Test void guestsAreLimitedPerAddressOnAiEndpointsOnly() throws Exception {
  String body = "{\"text\":\"cheap thai food\",\"userId\":\"guest-a\"}";
  for(int i=0;i<2;i++)
   mvc.perform(post("/api/ai/interpret-search").contentType(MediaType.APPLICATION_JSON).content(body))
    .andExpect(status().isOk());
  // a new guest id from the same address doesn't reset the count, and the assistant shares it
  mvc.perform(post("/api/assistant/chat").contentType(MediaType.APPLICATION_JSON)
    .content("{\"text\":\"hi\",\"userId\":\"guest-b\"}"))
   .andExpect(status().isTooManyRequests())
   .andExpect(jsonPath("$.code").value("AI_RATE_LIMITED"));
  // non-AI endpoints are untouched
  mvc.perform(get("/api/restaurants/cuisines")).andExpect(status().isOk());
 }
}
