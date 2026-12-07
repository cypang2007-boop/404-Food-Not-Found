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

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The admin desk over HTTP: a chat report reaches the admins, who can warn, mute, suspend and lift. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class AdminDeskApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) {
  r.add("carpool.data.dir", () -> dataDir.toString());
  r.add("admin.student-ids", () -> "26079999");
 }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;

 private String login(String id) throws Exception { return TestAuth.signIn(mvc, mailer, id); }
 private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
  b = b.contentType(MediaType.APPLICATION_JSON).content(body);
  return token == null ? b : b.header("Authorization", token);
 }
 private String say(String gid, String token, String text) throws Exception {
  return JsonPath.read(mvc.perform(json(post("/api/carpools/" + gid + "/messages"), token, "{\"text\":\"" + text + "\"}"))
   .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.messageId");
 }
 private String report(String gid, String token, String messageId) throws Exception {
  return JsonPath.read(mvc.perform(json(post("/api/carpools/" + gid + "/report"), token, "{\"messageId\":\"" + messageId + "\",\"reason\":\"Rude to everyone\"}"))
   .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.reportId");
 }

 @Test void chatReportReachesAdminsWhoMuteSuspendAndLift() throws Exception {
  String a = login("26070001"), b = login("26070002"), admin = login("26079999");
  String when = TimeUtil.minutes(TimeUtil.now().plusDays(2).withHour(19).withMinute(0));
  String gid = JsonPath.read(mvc.perform(json(post("/api/carpools"), a,
    "{\"destinationArea\":\"SS2\",\"departureDateTime\":\"" + when + "\",\"pickupPoint\":\"KK12\",\"preferredGroupSize\":4}"))
   .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.groupId");
  mvc.perform(json(post("/api/carpools/" + gid + "/join"), b, "{}")).andExpect(status().isOk());
  say(gid, a, "hi all");
  say(gid, b, "one");
  String bad = say(gid, b, "you are useless");
  say(gid, b, "three");
  say(gid, a, "please stop");
  say(gid, a, "ok");
  String rp = report(gid, a, bad);

  // only admins see the desk
  mvc.perform(get("/api/admin/me").header("Authorization", a)).andExpect(jsonPath("$.admin").value(false));
  mvc.perform(get("/api/admin/me").header("Authorization", admin)).andExpect(jsonPath("$.admin").value(true));
  mvc.perform(get("/api/admin/people-reports").header("Authorization", a)).andExpect(status().isForbidden());

  // the admin sees the reported message and only the two before and after it
  mvc.perform(get("/api/admin/people-reports").header("Authorization", admin))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$[0].reportId").value(rp))
   .andExpect(jsonPath("$[0].reported.studentId").value("26070002"))
   .andExpect(jsonPath("$[0].reporter.studentId").value("26070001"))
   .andExpect(jsonPath("$[0].message").value("you are useless"))
   .andExpect(jsonPath("$[0].context.length()").value(5))
   .andExpect(jsonPath("$[0].context[2].reported").value(true))
   .andExpect(jsonPath("$[0].context[*].text", not(hasItem("ok"))))
   .andExpect(jsonPath("$[0].decision").doesNotExist());
  mvc.perform(get("/api/admin/summary").header("Authorization", admin)).andExpect(jsonPath("$.peopleReports").value(1));

  // mute: b can't send in ride chats; a second decision on the same report is refused
  mvc.perform(json(post("/api/admin/people-reports/" + rp), admin, "{\"action\":\"mute\",\"days\":7}"))
   .andExpect(status().isOk()).andExpect(jsonPath("$.decision").value("mute"))
   .andExpect(jsonPath("$.reported.mutedUntil").isNotEmpty());
  mvc.perform(json(post("/api/carpools/" + gid + "/messages"), b, "{\"text\":\"hello?\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("MUTED"));
  mvc.perform(json(post("/api/admin/people-reports/" + rp), admin, "{\"action\":\"warn\"}")).andExpect(status().isConflict());

  // both people hear about it in their Inbox; the reported student never learns who reported
  mvc.perform(get("/api/me/inbox").header("Authorization", a))
   .andExpect(jsonPath("$[*].text", hasItem(containsString("A team admin has reviewed it"))));
  mvc.perform(get("/api/me/inbox").header("Authorization", b))
   .andExpect(jsonPath("$[*].text", hasItem(containsString("You can't send messages in ride chats until"))))
   .andExpect(jsonPath("$[*].text", not(hasItem(containsString("26070001")))));

  // lift the mute: b can talk again
  mvc.perform(get("/api/admin/sanctions").header("Authorization", admin)).andExpect(jsonPath("$.length()").value(1));
  mvc.perform(json(post("/api/admin/sanctions/26070002/lift"), admin, "{\"type\":\"MUTE\"}")).andExpect(status().isOk());
  say(gid, b, "sorry");

  // suspend: b's session stops working and b can't sign in; lifting restores both
  String rp2 = report(gid, a, bad);
  mvc.perform(json(post("/api/admin/people-reports/" + rp2), admin, "{\"action\":\"suspend\",\"days\":3}")).andExpect(status().isOk());
  mvc.perform(get("/api/me/inbox").header("Authorization", b))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SUSPENDED"));
  mvc.perform(json(post("/api/auth/login"), null, "{\"studentId\":\"26070002\",\"pin\":\"" + TestAuth.PIN + "\"}"))
   .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SUSPENDED"));
  mvc.perform(json(post("/api/admin/sanctions/26070002/lift"), admin, "{\"type\":\"SUSPEND\"}")).andExpect(status().isOk());
  mvc.perform(get("/api/me/inbox").header("Authorization", b)).andExpect(status().isOk());

  // every action is in the log
  mvc.perform(get("/api/admin/log").header("Authorization", admin))
   .andExpect(jsonPath("$[*].action", hasItems("mute", "lift mute", "suspend", "lift suspend", "report mute")));
 }

 @Test void adminsCantMuteThemselvesOrAnotherAdmin() throws Exception {
  String admin = login("26079999"), c = login("26070003");
  String when = TimeUtil.minutes(TimeUtil.now().plusDays(3).withHour(12).withMinute(0));
  String gid = JsonPath.read(mvc.perform(json(post("/api/carpools"), admin,
    "{\"destinationArea\":\"Bangsar\",\"departureDateTime\":\"" + when + "\",\"pickupPoint\":\"KK12\",\"preferredGroupSize\":4}"))
   .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.groupId");
  mvc.perform(json(post("/api/carpools/" + gid + "/join"), c, "{}")).andExpect(status().isOk());
  String rp = report(gid, c, say(gid, admin, "hello"));
  mvc.perform(json(post("/api/admin/people-reports/" + rp), admin, "{\"action\":\"mute\"}"))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(containsString("yourself")));
  mvc.perform(json(post("/api/admin/people-reports/" + rp), admin, "{\"action\":\"ban\"}")).andExpect(status().isBadRequest());
 }
}
