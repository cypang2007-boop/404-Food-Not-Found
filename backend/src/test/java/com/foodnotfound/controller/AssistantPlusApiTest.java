package com.foodnotfound.controller;

import com.foodnotfound.service.AiHelper;
import com.foodnotfound.util.CapturingMailer;
import com.foodnotfound.util.TimeUtil;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Path;
import java.util.Base64;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The assistant's "+" button: About my ride / my tastes / my plan, and a photo (AI key off here: no real call). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class AssistantPlusApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) {
  r.add("carpool.data.dir", () -> dataDir.toString());
  r.add("ai.api.key", () -> "");
 }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;

 private MockHttpServletRequestBuilder json(String path, String token, String body) {
  MockHttpServletRequestBuilder b = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
  return token == null ? b : b.header("Authorization", token);
 }

 @Test void aboutMyRideAnswersForMembersOnly() throws Exception {
  String a = TestAuth.signIn(mvc, mailer, "26080001"), c = TestAuth.signIn(mvc, mailer, "26080002");
  String when = TimeUtil.minutes(TimeUtil.now().plusDays(1).withHour(19).withMinute(0));
  String gid = JsonPath.read(mvc.perform(json("/api/carpools", a,
    "{\"destinationArea\":\"SS2\",\"departureDateTime\":\"" + when + "\",\"pickupPoint\":\"KK12\",\"preferredGroupSize\":4}"))
   .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.groupId");
  mvc.perform(json("/api/assistant/chat", a, "{\"text\":\"when do we leave and where do we meet?\",\"about\":\"ride\",\"rideId\":\"" + gid + "\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.reply").value(containsString("Leaves tomorrow")))
   .andExpect(jsonPath("$.reply").value(containsString("Meet at KK12")))
   .andExpect(jsonPath("$.sessionId").isNotEmpty());
  mvc.perform(json("/api/assistant/chat", a, "{\"text\":\"tell me about it\",\"about\":\"ride\",\"rideId\":\"" + gid + "\"}"))
   .andExpect(jsonPath("$.reply").value(containsString("**Ride to SS2**")))
   .andExpect(jsonPath("$.reply").value(containsString("3 seats left of 4")));
  mvc.perform(json("/api/assistant/chat", c, "{\"text\":\"who's going?\",\"about\":\"ride\",\"rideId\":\"" + gid + "\"}"))
   .andExpect(jsonPath("$.reply").value(startsWith("You're not in that ride")));
 }

 @Test void aboutMyTastesNeedsSignInAndSaysWhenEmpty() throws Exception {
  mvc.perform(json("/api/assistant/chat", null, "{\"text\":\"what should I eat?\",\"about\":\"tastes\",\"userId\":\"g1\"}"))
   .andExpect(jsonPath("$.reply").value(startsWith("Sign in")));
  String a = TestAuth.signIn(mvc, mailer, "26080003");
  mvc.perform(json("/api/assistant/chat", a, "{\"text\":\"what do I usually like?\",\"about\":\"tastes\"}"))
   .andExpect(jsonPath("$.reply").value(containsString("You haven't added any tastes yet")));
 }

 @Test void photoIsCheckedAndAnHonestReplyComesWhenAiIsOff() throws Exception {
  String jpeg = Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1});
  mvc.perform(json("/api/assistant/photo", null, "{\"text\":\"what dish is this?\",\"userId\":\"g2\",\"image\":\"" + jpeg + "\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.reply").value(startsWith("I can't look at photos right now")))
   .andExpect(jsonPath("$.intent").value("photo"));
  String notImage = Base64.getEncoder().encodeToString("hello, this is text".getBytes());
  mvc.perform(json("/api/assistant/photo", null, "{\"userId\":\"g2\",\"image\":\"" + notImage + "\"}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(containsString("JPEG or PNG")));
  mvc.perform(json("/api/assistant/photo", null, "{\"userId\":\"g2\"}")).andExpect(status().isBadRequest());
 }

 @Test void photoRequestCarriesTextAndImageParts() {
  String zhipu = AiHelper.photoRequestBody("glm-4v-flash", "sys", "what is it?", "QUJD", true);
  assertTrue(zhipu.contains("\"type\":\"image_url\"") && zhipu.contains("\"url\":\"QUJD\"") && zhipu.contains("\"text\":\"what is it?\""));
  assertTrue(AiHelper.photoRequestBody("m", null, "q", "QUJD", false).contains("data:image/jpeg;base64,QUJD"));
  assertEquals("ilmu-vision-v1.3", AiHelper.visionModelFor("https://api.ilmu.ai/v1/chat/completions", ""));
  assertEquals("glm-4v-flash", AiHelper.visionModelFor("https://open.bigmodel.cn/api/paas/v4/chat/completions", null));
  assertEquals("my-model", AiHelper.visionModelFor("https://api.ilmu.ai/v1/chat/completions", " my-model "));
 }

 @Test void planQuestionGetsThePlanAdded() {
  assertEquals("is there a later bus? (my plan: from KK12 to SS2, leaving 2026-12-08 19:00)",
   com.foodnotfound.service.AboutAnswerer.withPlan("is there a later bus?", "KK12", "SS2", "2026-12-08T19:00"));
 }
}
