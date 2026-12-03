package com.foodnotfound;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest @AutoConfigureMockMvc
class HealthControllerTest {
 @Autowired MockMvc mockMvc;
 @Test void healthEndpointReturnsOk() throws Exception {
  mockMvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok")).andExpect(jsonPath("$.apiVersion").value(com.foodnotfound.controller.HealthController.API_VERSION));
 }
}
