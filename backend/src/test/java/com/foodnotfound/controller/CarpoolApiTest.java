package com.foodnotfound.controller;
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

/** HTTP contract (§1, §2, §4) via MockMvc. #51 data lives in a JUnit @TempDir, deleted afterwards. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class CarpoolApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void dataDir(DynamicPropertyRegistry registry) { registry.add("carpool.data.dir", () -> dataDir.toString()); }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;

 private static String at(int days, int hour) { return TimeUtil.minutes(TimeUtil.now().plusDays(days).withHour(hour).withMinute(0)); }

 /** #18 accounts are created through the emailed code (captured by CapturingMailer, never really sent). */
 private String login(String id) throws Exception { return TestAuth.signIn(mvc, mailer, id); }
 private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
  b = b.contentType(MediaType.APPLICATION_JSON).content(body);
  return token==null ? b : b.header("Authorization", token);
 }
 private String createBody(String area, String when, int size) {
  return "{\"destinationArea\":\""+area+"\",\"departureDateTime\":\""+when+"\",\"pickupPoint\":\"KK12\",\"preferredGroupSize\":"+size+"}";
 }

 @Test void fullFlowCreateMatchJoinChatLeave() throws Exception {
  String a = login("26010001"), b = login("26010002");
  String when = at(2,19);
  String created = mvc.perform(json(post("/api/carpools"), a, createBody("SS2", when, 4)))
   .andExpect(status().isCreated())
   .andExpect(jsonPath("$.creatorId").value("26010001"))
   .andExpect(jsonPath("$.memberUserIds[0]").value("26010001"))
   .andExpect(jsonPath("$.chatOpen").value(true))
   .andReturn().getResponse().getContentAsString();
  String gid = JsonPath.read(created, "$.groupId");

  mvc.perform(get("/api/carpools/matches").param("destinationArea","ss 2").param("departureDateTime",when).header("Authorization", b))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[0].groupId").value(gid))
   .andExpect(jsonPath("$[0].matchType").value("SAME_AREA"))
   .andExpect(jsonPath("$[0].memberUserIds").doesNotExist()); // #12
  mvc.perform(get("/api/carpools/matches").param("destinationArea","SS2").param("departureDateTime",when).header("Authorization", a))
   .andExpect(jsonPath("$.length()").value(0)); // own group hidden

  mvc.perform(json(post("/api/carpools/"+gid.toLowerCase()+"/join"), b, "{}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.memberCount").value(2));
  mvc.perform(json(post("/api/carpools/"+gid+"/messages"), b, "{\"text\":\"hi | everyone\\nsee you\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.senderId").value("26010002")).andExpect(jsonPath("$.type").value("USER"));
  mvc.perform(get("/api/carpools/"+gid+"/messages").header("Authorization", a))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[0].type").value("SYSTEM"))
   .andExpect(jsonPath("$[1].text").value("hi | everyone\nsee you"));
  mvc.perform(get("/api/carpools/"+gid+"/members").header("Authorization", a))
   .andExpect(jsonPath("$.creatorId").value("26010001")).andExpect(jsonPath("$.members.length()").value(2));
  mvc.perform(get("/api/carpools/groups").header("Authorization", b))
   .andExpect(jsonPath("$[0].messageCount").value(2));
  mvc.perform(json(post("/api/carpools/"+gid+"/leave"), b, "{}")).andExpect(jsonPath("$.memberCount").value(1));
  mvc.perform(json(post("/api/carpools/"+gid+"/leave"), a, "{}"))
   .andExpect(jsonPath("$.status").value("CLOSED")).andExpect(jsonPath("$.closedReason").value("EVERYONE_LEFT"));
  mvc.perform(json(post("/api/carpools/"+gid+"/join"), b, "{}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("GROUP_CLOSED"));
 }

 @Test void authRequiredAndImpersonationBlocked() throws Exception { // #1 #2
  String a = login("26020001");
  mvc.perform(json(post("/api/carpools"), null, createBody("Bangsar", at(3,12), 4)))
   .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
  mvc.perform(json(post("/api/carpools"), a, "{\"userId\":\"26020002\",\"destinationArea\":\"Bangsar\",\"departureDateTime\":\""+at(3,12)+"\",\"pickupPoint\":\"KK12\",\"preferredGroupSize\":4}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_YOU"));
  mvc.perform(get("/api/carpools/groups").param("userId","26020002").header("Authorization", a))
   .andExpect(status().isForbidden());
  mvc.perform(json(post("/api/auth/login"), null, "{\"studentId\":\"26020001\",\"pin\":\"999999\"}"))
   .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("WRONG_PIN"));
  mvc.perform(json(post("/api/auth/login"), null, "{\"studentId\":\"u1\",\"pin\":\"123456\"}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("Student ID must be 8 digits, e.g. 26005281"));
  mvc.perform(get("/api/auth/me").header("Authorization", a)).andExpect(jsonPath("$.studentId").value("26020001"));
 }

 @Test void nonMembersCannotSeeGroupOrChat() throws Exception { // #14
  String a = login("26030001"), x = login("26030009");
  String gid = JsonPath.read(mvc.perform(json(post("/api/carpools"), a, createBody("KLCC", at(4,20), 3)))
   .andReturn().getResponse().getContentAsString(), "$.groupId");
  mvc.perform(get("/api/carpools/groups/"+gid).header("Authorization", x))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_MEMBER"));
  mvc.perform(get("/api/carpools/"+gid+"/messages").header("Authorization", x)).andExpect(status().isForbidden());
  mvc.perform(get("/api/carpools/groups/GR-424242").header("Authorization", x))
   .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").exists());
 }

 @Test void matchesExistThenForce() throws Exception { // #81
  String a = login("26040001"), b = login("26040002");
  String when = at(5,18);
  mvc.perform(json(post("/api/carpools"), a, createBody("TTDI", when, 4))).andExpect(status().isCreated());
  mvc.perform(json(post("/api/carpools"), b, createBody("taman tun dr ismail", when, 4)))
   .andExpect(status().isConflict())
   .andExpect(jsonPath("$.code").value("MATCHES_EXIST"))
   .andExpect(jsonPath("$.matches.length()").value(1));
  mvc.perform(json(post("/api/carpools"), b, "{\"destinationArea\":\"TTDI\",\"departureDateTime\":\""+when+"\",\"preferredGroupSize\":4,\"pickupPoint\":\"KK12\",\"force\":true}"))
   .andExpect(status().isCreated());
 }

 @Test void badInputShapes() throws Exception { // #44 #49
  String a = login("26050001");
  mvc.perform(json(post("/api/carpools"), a, createBody("SS3", at(2,19), 0).replace(":0}", ":4.5}")))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_FIELD"))
   .andExpect(jsonPath("$.error").value(containsString("whole number")));
  mvc.perform(json(post("/api/carpools"), a, "{not json"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_JSON"));
  mvc.perform(json(post("/api/carpools"), a, createBody("<script>", at(2,19), 4))).andExpect(status().isBadRequest());
  mvc.perform(json(post("/api/carpools"), a, createBody("SS3", "tomorrow 7pm", 4))).andExpect(status().isBadRequest());
  mvc.perform(get("/api/carpools/matches").param("destinationArea","S").param("departureDateTime",at(2,19)))
   .andExpect(status().isBadRequest());
  mvc.perform(get("/api/carpools/matches").param("destinationArea","SS2"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MISSING_PARAM"));
  mvc.perform(get("/api/carpools/matches").param("destinationArea","SS2").param("departureDateTime",at(2,19)).param("flexBeforeMinutes","ten"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAM"));
  mvc.perform(get("/api/nope")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
  mvc.perform(get("/api/carpools/all")).andExpect(status().is4xxClientError()).andExpect(jsonPath("$.code").exists()); // #12 removed
 }

 @Test void personalInfoAndAreas() throws Exception {
  String a = login("26060001");
  String gid = JsonPath.read(mvc.perform(json(post("/api/carpools"), a, createBody("Brickfields", at(6,19), 3)))
   .andReturn().getResponse().getContentAsString(), "$.groupId");
  mvc.perform(json(post("/api/carpools/"+gid+"/messages"), a, "{\"text\":\"call 012-3456789\"}"))
   .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PERSONAL_INFO"));
  mvc.perform(json(post("/api/carpools/"+gid+"/messages"), a, "{\"text\":\"call 012-3456789\",\"allowPersonalInfo\":true}"))
   .andExpect(status().isOk());
  mvc.perform(get("/api/areas"))
   .andExpect(jsonPath("$.areas[?(@.name=='Mid Valley')].aliases[*]", hasItem("midvalley")))
   .andExpect(jsonPath("$.pickupPoints", hasItem("KK8")));
  mvc.perform(get("/api/carpools")).andExpect(jsonPath("$[0].memberUserIds").doesNotExist());
 }

 /** #12/#97 CarpoolGroup has no @JsonIgnore any more, so prove no public response carries member IDs or the creator. */
 @Test void noEndpointLeaksMemberIds() throws Exception {
  String a = login("26070001"), x = login("26070009");
  String when = at(3,20);
  String gid = JsonPath.read(mvc.perform(json(post("/api/carpools"), a, createBody("Bangsar South", when, 4)))
   .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.groupId");
  String[] bodies = {
   mvc.perform(get("/api/carpools")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
   mvc.perform(get("/api/carpools").header("Authorization", x)).andReturn().getResponse().getContentAsString(),
   mvc.perform(get("/api/carpools/matches").param("destinationArea","Bangsar South").param("departureDateTime",when).header("Authorization", x))
    .andExpect(jsonPath("$[0].groupId").value(gid)).andReturn().getResponse().getContentAsString(),
   mvc.perform(get("/api/carpools/matches").param("destinationArea","Bangsar South").param("departureDateTime",when))
    .andReturn().getResponse().getContentAsString(),
   mvc.perform(json(post("/api/ai/outing-plan"), x, "{\"destinationArea\":\"Bangsar South\",\"departureDateTime\":\""+when+"\"}"))
    .andExpect(status().isOk())
    // plan.js reads these names from carpoolOptions
    .andExpect(jsonPath("$.carpoolOptions[0].destinationArea").value("Bangsar South"))
    .andExpect(jsonPath("$.carpoolOptions[0].memberCount").value(1))
    .andExpect(jsonPath("$.carpoolOptions[0].capacity").value(4))
    .andExpect(jsonPath("$.carpoolOptions[0].departureDateTime").value(when))
    .andReturn().getResponse().getContentAsString(),
   mvc.perform(json(post("/api/ai/outing-plan"), null, "{\"destinationArea\":\"Bangsar South\",\"departureDateTime\":\""+when+"\"}"))
    .andReturn().getResponse().getContentAsString(),
   mvc.perform(json(post("/api/carpools"), x, createBody("Bangsar South", when, 4)))   // 409 MATCHES_EXIST body
    .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString()
  };
  for(String b:bodies) {
   org.junit.jupiter.api.Assertions.assertFalse(b.contains("memberUserIds"), b);
   org.junit.jupiter.api.Assertions.assertFalse(b.contains("creatorId"), b);
   org.junit.jupiter.api.Assertions.assertFalse(b.contains("26070001"), "the creator's student ID must not appear: "+b);
  }
 }

 /** Every new ride names one meeting point (where the Grab picks everyone up); an edit can move it, not remove it. */
 @Test void meetingPointIsRequired() throws Exception {
  String a = login("26090001");
  String when = at(4,15);
  mvc.perform(json(post("/api/carpools"), a, "{\"destinationArea\":\"Bangsar\",\"departureDateTime\":\""+when+"\",\"preferredGroupSize\":4}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(containsString("meeting point")));
  mvc.perform(json(post("/api/carpools"), a, "{\"destinationArea\":\"Bangsar\",\"departureDateTime\":\""+when+"\",\"preferredGroupSize\":4,\"pickupPoint\":\"  \"}"))
   .andExpect(status().isBadRequest());
  String gid = JsonPath.read(mvc.perform(json(post("/api/carpools"), a, createBody("Bangsar", when, 4)))
   .andExpect(status().isCreated()).andExpect(jsonPath("$.pickupPoint").value("KK12"))
   .andReturn().getResponse().getContentAsString(), "$.groupId");
  mvc.perform(json(patch("/api/carpools/"+gid), a, "{\"pickupPoint\":\"\"}")).andExpect(status().isBadRequest());
  mvc.perform(json(patch("/api/carpools/"+gid), a, "{\"pickupPoint\":\"kk8\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.pickupPoint").value("KK8"));
 }

 /** #49/#97 error bodies are written by our JsonText: exact shape, nulls omitted, matches[] complete. */
 @Test void errorBodyShapeIsExact() throws Exception {
  String a = login("26080001"), b = login("26080002");
  String when = at(4,13);
  mvc.perform(json(post("/api/carpools"), a, "{\"destinationArea\":\"Sea Park\",\"departureDateTime\":\""+when+"\",\"preferredGroupSize\":4,\"pickupPoint\":\"KK8\"}"))
   .andExpect(status().isCreated());
  String body = mvc.perform(json(post("/api/carpools"), b, createBody("Sea Park", when, 4)))
   .andExpect(status().isConflict())
   .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
   .andExpect(jsonPath("$.code").value("MATCHES_EXIST"))
   .andExpect(jsonPath("$.groupId").doesNotExist())
   .andExpect(jsonPath("$.matches[0].destinationArea").value("Sea Park"))
   .andExpect(jsonPath("$.matches[0].seatsLeft").value(3))
   .andExpect(jsonPath("$.matches[0].pickupPoint").value("KK8"))
   .andExpect(jsonPath("$.matches[0].matchType").value("SAME_AREA"))
   .andExpect(jsonPath("$.matches[0].minutesFromQuery").value(0))
   .andExpect(jsonPath("$.matches[0].whyMatched").exists())
   .andExpect(jsonPath("$.matches[0].timeExplanation").exists())
   .andExpect(jsonPath("$.matches[0].returnBy").value(nullValue()))
   .andReturn().getResponse().getContentAsString();
  org.junit.jupiter.api.Assertions.assertTrue(body.startsWith("{\"error\":"), body);
  for(String k:new String[]{"groupId","departureDateTime","status","memberCount","capacity","pickupMatch","returnNote"})
   org.junit.jupiter.api.Assertions.assertTrue(body.contains("\""+k+"\""), k);
  String plain = mvc.perform(get("/api/nope")).andReturn().getResponse().getContentAsString();
  org.junit.jupiter.api.Assertions.assertEquals("{\"error\":\"No such endpoint: /api/nope\",\"code\":\"NOT_FOUND\"}", plain);
 }
}
