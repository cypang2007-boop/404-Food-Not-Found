package com.foodnotfound.controller;

import com.foodnotfound.util.CapturingMailer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.Path;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class AvatarApiTest {
 @TempDir static Path tempDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) { r.add("carpool.data.dir", () -> tempDir.resolve("data").toString()); }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;

 @Test void uploadPersistsAvatarFilenameInOwnerSettings() throws Exception {
  String auth = TestAuth.signIn(mvc, mailer, "26005291");
  MockMultipartFile photo = new MockMultipartFile("file", "NgWeiBinPhoto.jpg", "image/jpeg",
   new byte[]{(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xD9});

  String body = mvc.perform(multipart("/api/auth/avatar").file(photo).header("Authorization", auth))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.avatar", matchesPattern("26005291-[0-9a-f]{16}[.]jpg")))
   .andReturn().getResponse().getContentAsString();
  String saved = com.jayway.jsonpath.JsonPath.read(body, "$.avatar");
  mvc.perform(get("/api/auth/settings").header("Authorization", auth))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.settings.avatar").value(saved));
  // served by its stored name; the student ID alone can't be used to fetch someone's photo
  mvc.perform(get("/api/avatars/" + saved)).andExpect(status().isOk())
   .andExpect(header().string("X-Content-Type-Options", "nosniff"));
  mvc.perform(get("/api/avatars/26005291.jpg")).andExpect(status().isNotFound());

  // a new upload replaces the old file
  mvc.perform(multipart("/api/auth/avatar").file(photo).header("Authorization", auth)).andExpect(status().isOk());
  mvc.perform(get("/api/avatars/" + saved)).andExpect(status().isNotFound());
 }

 /** The bug: chat and trip cards showed initials because the public profile hid "<id>-<random>.jpg" names. */
 @Test void othersSeeTheUploadedPhoto() throws Exception {
  String auth = TestAuth.signIn(mvc, mailer, "26005292");
  MockMultipartFile photo = new MockMultipartFile("file", "me.jpg", "image/jpeg",
   new byte[]{(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xD9});
  String body = mvc.perform(multipart("/api/auth/avatar").file(photo).header("Authorization", auth))
   .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
  String saved = com.jayway.jsonpath.JsonPath.read(body, "$.avatar");
  mvc.perform(get("/api/auth/profile-public").param("studentId", "26005292"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.avatarFile").value(saved));
  assertTrue(AvatarController.isAvatarFileOf("26005292", "26005292.png"), "old names still work");
  assertFalse(AvatarController.isAvatarFileOf("26005292", "26005293-0123456789abcdef.jpg"), "never another student's file");
  assertFalse(AvatarController.isAvatarFileOf("26005292", "26005292-../x.jpg"));
 }
}
