package com.foodnotfound.controller;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** M4-6 acceptance (spec §2.6): happy path + error contract. Unique temp data dir per JVM run. */
@SpringBootTest(properties = {"carpool.data.dir=target/test-carpool-data"})
@AutoConfigureMockMvc
class CarpoolApiTest {
 @Autowired MockMvc mvc;

 @DynamicPropertySource
 static void uniqueDataDir(DynamicPropertyRegistry registry) {
  registry.add("carpool.data.dir",
   () -> java.nio.file.Files.exists(java.nio.file.Path.of("target/test-carpool-data"))
     ? "target/test-carpool-data-" + System.currentTimeMillis() : "target/test-carpool-data");
 }

 private static final String FUTURE = java.time.LocalDateTime.now().plusDays(2).withHour(19).withMinute(0).withNano(0).toString();

 @Test void createMatchJoinMessageLeaveClosure() throws Exception {
  mvc.perform(post("/api/carpools").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u1\",\"destinationArea\":\"SS2\",\"departureDateTime\":\""+FUTURE+"\",\"preferredGroupSize\":4}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.requestId").value("CR-1"))
   .andExpect(jsonPath("$.status").value("OPEN"));

  mvc.perform(get("/api/carpools/matches?destinationArea=ss2&departureDateTime="+FUTURE+"&userId=u2"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.length()").value(1))
   .andExpect(jsonPath("$[0].groupId").value("GR-1"));

  mvc.perform(post("/api/carpools/GR-1/join").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u2\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.memberCount").value(2));

  mvc.perform(post("/api/carpools/GR-1/messages").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u2\",\"text\":\"hi everyone\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.text").value("hi everyone"));

  mvc.perform(get("/api/carpools/GR-1/messages"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.length()").value(1));

  mvc.perform(get("/api/carpools/groups?userId=u2"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.length()").value(1));

  mvc.perform(post("/api/carpools/GR-1/leave").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u2\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.memberCount").value(1));

  mvc.perform(post("/api/carpools/GR-1/leave").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u1\"}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.status").value("CLOSED"));

  // closed group rejects joins and messages (409)
  mvc.perform(post("/api/carpools/GR-1/join").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u3\"}"))
   .andExpect(status().isConflict());
  mvc.perform(post("/api/carpools/GR-1/messages").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u3\",\"text\":\"hello?\"}"))
   .andExpect(status().isConflict());
 }

 @Test void errorCodesForInvalidCreate() throws Exception {
  mvc.perform(post("/api/carpools").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u1\",\"destinationArea\":\"\",\"departureDateTime\":\""+FUTURE+"\",\"preferredGroupSize\":4}"))
   .andExpect(status().isBadRequest())
   .andExpect(jsonPath("$.error").exists());
  mvc.perform(post("/api/carpools").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u1\",\"destinationArea\":\"SS2\",\"departureDateTime\":\"tomorrow 7pm\",\"preferredGroupSize\":4}"))
   .andExpect(status().isBadRequest());
  mvc.perform(post("/api/carpools").contentType(MediaType.APPLICATION_JSON)
    .content("{\"userId\":\"u1\",\"destinationArea\":\"SS2\",\"departureDateTime\":\""+FUTURE+"\",\"preferredGroupSize\":9}"))
   .andExpect(status().isBadRequest());
 }

 @Test void unknownGroupIs404() throws Exception {
  mvc.perform(get("/api/carpools/groups/GR-424242"))
   .andExpect(status().isNotFound())
   .andExpect(jsonPath("$.error").exists());
 }
}
