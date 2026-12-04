package com.foodnotfound.controller;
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
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** v3 HTTP contract: /board, /{id}/fare, the new GroupView/MatchResult fields, explicit remember + undo. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class RidesV3ApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void dataDir(DynamicPropertyRegistry registry) { registry.add("carpool.data.dir", () -> dataDir.toString()); }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;

 private static String at(int days, int hour) { return TimeUtil.minutes(TimeUtil.now().plusDays(days).withHour(hour).withMinute(0)); }
 private String login(String id) throws Exception { return TestAuth.signIn(mvc, mailer, id); }
 private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
  b = b.contentType(MediaType.APPLICATION_JSON).content(body);
  return token==null ? b : b.header("Authorization", token);
 }
 private String create(String token, String area, String when, int size) throws Exception {
  return JsonPath.read(mvc.perform(json(post("/api/carpools"), token,
   "{\"destinationArea\":\""+area+"\",\"departureDateTime\":\""+when+"\",\"preferredGroupSize\":"+size+",\"pickupPoint\":\"KK12\",\"force\":true}"))
   .andExpect(status().isCreated())
   .andExpect(jsonPath("$.fareEstimate.label").value(containsString("(estimate)")))
   .andExpect(jsonPath("$.departureLabel").exists())
   .andExpect(jsonPath("$.leavesIn").value(startsWith("in ")))
   .andExpect(jsonPath("$.fareTotal").value(nullValue()))
   .andReturn().getResponse().getContentAsString(), "$.groupId");
 }

 @Test void boardIsPublicFlagsMineAndNeverLeaksMemberIds() throws Exception {
  String a = login("26110001"), b = login("26110002");
  String g1 = create(a, "SS2", at(1, 19), 4);
  String g2 = create(b, "SS3", at(1, 21), 2);
  mvc.perform(json(post("/api/carpools/"+g2+"/join"), a, "{}")).andExpect(status().isOk()); // g2 is now FULL
  String anon = mvc.perform(get("/api/carpools/board").param("area", "SS2").param("day", "tomorrow"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.total").value(2))
   .andExpect(jsonPath("$.sections[0].key").value("tomorrow"))
   .andExpect(jsonPath("$.sections[0].title").value(startsWith("Tomorrow · ")))
   .andExpect(jsonPath("$.sections[0].groups[0].groupId").value(g1))
   .andExpect(jsonPath("$.sections[0].groups[0].nearby").value(false))
   .andExpect(jsonPath("$.sections[0].groups[0].mine").value(nullValue()))
   .andExpect(jsonPath("$.sections[0].groups[0].departureLabel").value("Tomorrow 7:00 pm"))
   .andExpect(jsonPath("$.sections[0].groups[0].fareEstimate.perPersonMin").value(3.0))
   .andExpect(jsonPath("$.sections[0].groups[0].fareEstimate.sharedBy").value(4))
   .andExpect(jsonPath("$.sections[0].groups[1].groupId").value(g2))
   .andExpect(jsonPath("$.sections[0].groups[1].status").value("FULL"))
   .andExpect(jsonPath("$.sections[0].groups[1].seatsLeft").value(0))
   .andExpect(jsonPath("$.sections[0].groups[1].nearby").value(true))
   .andExpect(jsonPath("$.popularAreas[0]").value("SS2"))
   .andReturn().getResponse().getContentAsString();
  String signedIn = mvc.perform(get("/api/carpools/board").header("Authorization", b))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.sections[0].groups[0].mine").value(false))
   .andExpect(jsonPath("$.sections[0].groups[1].mine").value(true))
   .andReturn().getResponse().getContentAsString();
  for(String body:new String[]{anon, signedIn}) {
   assertFalse(body.contains("26110001") || body.contains("26110002"), "no member IDs on the public board: "+body);
   assertFalse(body.contains("memberUserIds") || body.contains("creatorId"), body);
  }
  mvc.perform(get("/api/carpools/board").param("day", "someday")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").exists());
  mvc.perform(get("/api/carpools/board").param("from", "7pm")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/carpools").header("Authorization", b)).andExpect(jsonPath("$[0].fareEstimate.label").exists());
  mvc.perform(get("/api/carpools/matches").param("destinationArea", "SS2").param("departureDateTime", at(1, 19)))
   .andExpect(jsonPath("$[0].fareEstimate.totalMin").value(11)).andExpect(jsonPath("$[0].departureLabel").value("Tomorrow 7:00 pm"));
 }

 @Test void fareSplitMembersOnlyValidatedAndRecomputedOnJoin() throws Exception {
  String a = login("26120001"), b = login("26120002"), x = login("26120009");
  String g = create(a, "Mid Valley", at(2, 19), 4);
  mvc.perform(json(post("/api/carpools/"+g+"/fare"), null, "{\"total\":18.40}")).andExpect(status().isUnauthorized());
  mvc.perform(json(post("/api/carpools/"+g+"/fare"), x, "{\"total\":18.40}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_MEMBER"));
  for(String bad:new String[]{"{\"total\":18.405}", "{\"total\":0.2}", "{\"total\":600}", "{\"total\":\"abc\"}", "{}", "not json", "{\"total\":true}"})
   mvc.perform(json(post("/api/carpools/"+g+"/fare"), a, bad)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
  mvc.perform(json(post("/api/carpools/"+g+"/fare"), a, "{\"total\":18.40,\"userId\":\"26120002\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOU"));
  mvc.perform(json(post("/api/carpools/"+g+"/fare"), a, "{\"total\":18.40}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.fareTotal").value(18.4))
   .andExpect(jsonPath("$.farePerPerson").value(18.4));
  mvc.perform(json(post("/api/carpools/"+g+"/join"), b, "{}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.farePerPerson").value(9.2)).andExpect(jsonPath("$.fareTotal").value(18.4));
  mvc.perform(get("/api/carpools/groups/"+g).header("Authorization", a)).andExpect(jsonPath("$.farePerPerson").value(9.2));
  mvc.perform(get("/api/carpools/"+g+"/messages").header("Authorization", b))
   .andExpect(jsonPath("$[*].text", hasItem("26120001 set the Grab fare: RM 18.40 ÷ 1 = RM 18.40 each")));
  mvc.perform(json(post("/api/carpools/"+g+"/fare"), b, "{\"total\":null}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.fareTotal").value(nullValue())).andExpect(jsonPath("$.farePerPerson").value(nullValue()));
  mvc.perform(get("/api/carpools/"+g+"/messages").header("Authorization", a))
   .andExpect(jsonPath("$[*].text", hasItem("26120002 cleared the Grab fare")));
  mvc.perform(json(post("/api/carpools/"+g+"/fare"), b, "{\"total\":\"12\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.farePerPerson").value(6.0));
 }

 @Test void explicitRememberSavesAndUndoDeletesIt() throws Exception {
  String a = login("26130001");
  String body = mvc.perform(json(post("/api/assistant/chat"), a, "{\"text\":\"I love japanese, spicy, remember\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.reply").value("Saved: “I love japanese, spicy” → 🍣 likes Japanese · 🌶 likes spicy"))
   .andExpect(jsonPath("$.actions[0].type").value("undo_pref"))
   .andExpect(jsonPath("$.actions[0].label").value("Undo"))
   .andExpect(jsonPath("$.usedNotes").isArray())
   .andExpect(jsonPath("$.suggestions[0]").value("What do you remember about me?"))
   .andReturn().getResponse().getContentAsString();
  String noteId = JsonPath.read(body, "$.actions[0].value");
  mvc.perform(get("/api/ai/preferences").header("Authorization", a)).andExpect(jsonPath("$.notes[0].id").value(noteId));
  mvc.perform(delete("/api/ai/preferences/"+noteId).header("Authorization", a)).andExpect(status().isOk());
  mvc.perform(get("/api/ai/preferences").header("Authorization", a)).andExpect(jsonPath("$.notes.length()").value(0));
  mvc.perform(json(post("/api/assistant/chat"), null, "{\"text\":\"hi\"}"))
   .andExpect(jsonPath("$.suggestions.length()").value(3)).andExpect(jsonPath("$.usedNotes.length()").value(0));
 }
}
