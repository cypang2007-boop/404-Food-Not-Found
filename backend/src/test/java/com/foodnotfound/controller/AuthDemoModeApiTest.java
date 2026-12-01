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
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #18 dev fallback: the real SmtpMailer with no host → code goes to the server log, delivery "server-log", never in the response. */
@SpringBootTest
@AutoConfigureMockMvc
class AuthDemoModeApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) {
  r.add("carpool.data.dir", () -> dataDir.toString());
  r.add("mail.smtp.host", () -> "");   // even if a local config.properties has SMTP, this test never sends
 }
 @Autowired MockMvc mvc;

 @Test void noSmtpMeansServerLog() throws Exception {
  String body = mvc.perform(post("/api/auth/request-code").contentType(MediaType.APPLICATION_JSON)
    .content("{\"studentId\":\"26005286\",\"purpose\":\"register\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.delivery").value("server-log"))
   .andExpect(jsonPath("$.sentTo").value("2600****@siswa.um.edu.my"))
   .andReturn().getResponse().getContentAsString();
  assertFalse(body.matches("(?s).*\\d{6}.*"), "no 6-digit code in the response: "+body);
 }
}
