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
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class SocialApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void dataDir(DynamicPropertyRegistry registry) { registry.add("carpool.data.dir", () -> dataDir.toString()); }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;

 private String login(String id) throws Exception { return TestAuth.signIn(mvc, mailer, id); }
 private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String token, String body) {
  return request.contentType(MediaType.APPLICATION_JSON).content(body).header("Authorization", token);
 }
 private static String at(int days, int hour) { return TimeUtil.minutes(TimeUtil.now().plusDays(days).withHour(hour).withMinute(0)); }

 @Test void friendRequestsNeedAConnectionAndNearbySharingIsMutualAndEphemeral() throws Exception {
  String rider = login("26200001"), passenger = login("26200002");
  String when = at(4, 18);
  String created = mvc.perform(json(post("/api/carpools"), rider,
    "{\"destinationArea\":\"TTDI\",\"departureDateTime\":\""+when+"\",\"pickupPoint\":\"KK12\",\"preferredGroupSize\":4}"))
   .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
  String groupId = JsonPath.read(created, "$.groupId");
  mvc.perform(json(post("/api/carpools/"+groupId+"/join"), passenger, "{}"))
   .andExpect(status().isOk());

  mvc.perform(json(post("/api/social/friend-requests"), rider, "{\"studentId\":\"26200002\"}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true));
  mvc.perform(json(post("/api/social/friend-requests"), rider, "{\"studentId\":\"26200002\"}"))
   .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_PENDING"));
  mvc.perform(get("/api/social/connections").header("Authorization", rider))
   .andExpect(status().isOk()).andExpect(jsonPath("$.outgoing[0].studentId").value("26200002"));
  mvc.perform(get("/api/social/connections").header("Authorization", passenger))
   .andExpect(status().isOk()).andExpect(jsonPath("$.incoming[0].studentId").value("26200001"));

  mvc.perform(post("/api/social/friend-requests/26200001/accept").header("Authorization", passenger))
   .andExpect(status().isOk());
  mvc.perform(get("/api/social/connections").header("Authorization", rider))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.friends[0].studentId").value("26200002"))
   .andExpect(jsonPath("$.friends[0].activeGroupId").value(groupId));

  String first = login("26200003"), second = login("26200004");
  mvc.perform(json(put("/api/social/location/area"), first, "{\"areaCode\":\"LIBRARY\"}"))
   .andExpect(status().isOk());
  mvc.perform(get("/api/social/profile").param("studentId", "26200004").header("Authorization", first))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PROFILE_PRIVATE"));
  // the second student turned off "let others find me", so a stranger can't add them yet
  mvc.perform(json(put("/api/auth/settings"), second, "{\"settings\":{\"searchable\":\"no\"}}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.settings.searchable").value("no"));
  mvc.perform(json(post("/api/social/friend-requests"), first, "{\"studentId\":\"26200004\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_DISCOVERABLE"));

  mvc.perform(json(put("/api/social/location/area"), second, "{\"areaCode\":\"LIBRARY\"}"))
   .andExpect(status().isOk());
  mvc.perform(get("/api/social/nearby").header("Authorization", first))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[0].studentId").value("26200004"))
   .andExpect(jsonPath("$[0].proximity").value("Same campus area"))
   .andExpect(jsonPath("$[0].latitude").doesNotExist())
   .andExpect(jsonPath("$[0].longitude").doesNotExist());
  mvc.perform(get("/api/social/profile").param("studentId", "26200004").header("Authorization", first))
   .andExpect(status().isOk()).andExpect(jsonPath("$.studentId").value("26200004"));
  mvc.perform(json(post("/api/social/friend-requests"), first, "{\"studentId\":\"26200004\"}"))
   .andExpect(status().isOk());
  mvc.perform(delete("/api/social/location").header("Authorization", second))
   .andExpect(status().isOk());
  mvc.perform(get("/api/social/nearby").header("Authorization", first))
   .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

  mvc.perform(json(put("/api/social/location/area"), rider, "{\"areaCode\":\"LIBRARY\"}"))
   .andExpect(status().isOk());
  mvc.perform(json(put("/api/social/location/area"), passenger, "{\"areaCode\":\"LIBRARY\"}"))
   .andExpect(status().isOk());
  String riderNearby = mvc.perform(get("/api/social/nearby").header("Authorization", rider))
   .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  List<Map<String, Object>> nearbyUsers = JsonPath.read(riderNearby, "$");
  Map<String, Object> passengerProfile = nearbyUsers.stream()
   .filter(profile -> "26200002".equals(profile.get("studentId")))
   .findFirst().orElseThrow();
  assertEquals(groupId, passengerProfile.get("activeGroupId"));
 }
 @Test void studentsCanBeFoundByNameOrIdUnlessTheyHide() throws Exception {
  String me = login("26300001"), maya = login("26300002"), hidden = login("26300003");
  mvc.perform(json(put("/api/auth/profile"), maya, "{\"displayName\":\"Maya Tan\"}"));
  mvc.perform(json(put("/api/auth/profile"), hidden, "{\"displayName\":\"Maya Lim\"}"));
  mvc.perform(json(put("/api/auth/settings"), hidden, "{\"settings\":{\"searchable\":\"no\"}}")).andExpect(status().isOk());

  mvc.perform(get("/api/social/search").param("q", "maya").header("Authorization", me))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.results.length()").value(1))            // the hidden Maya is not listed
   .andExpect(jsonPath("$.results[0].studentId").value("26300002"))
   .andExpect(jsonPath("$.results[0].canRequestFriend").value(true))
   .andExpect(jsonPath("$.results[0].residence").doesNotExist())   // strangers see name, photo and faculty only
   .andExpect(jsonPath("$.youCanBeFound").value(true));
  mvc.perform(get("/api/social/search").param("q", "26300002").header("Authorization", me))
   .andExpect(status().isOk()).andExpect(jsonPath("$.results[0].displayName").value("Maya Tan"));
  mvc.perform(get("/api/social/search").param("q", "26300001").header("Authorization", me))
   .andExpect(status().isOk()).andExpect(jsonPath("$.results.length()").value(0)); // never yourself
  mvc.perform(get("/api/social/search").param("q", "m").header("Authorization", me)).andExpect(status().isBadRequest());
  mvc.perform(get("/api/social/search").param("q", "maya")).andExpect(status().isUnauthorized());

  // found by search, so a friend request works; the hidden student can't be added by a stranger
  mvc.perform(json(post("/api/social/friend-requests"), me, "{\"studentId\":\"26300002\"}")).andExpect(status().isOk());
  mvc.perform(json(post("/api/social/friend-requests"), me, "{\"studentId\":\"26300003\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_DISCOVERABLE"));
 }
}
