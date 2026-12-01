package com.foodnotfound.controller;
import com.foodnotfound.util.CapturingMailer;
import com.jayway.jsonpath.JsonPath;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** #18 test helper: sign in with PIN 123456, creating the account first through the emailed code when needed. */
final class TestAuth {
 private TestAuth() {}
 static final String PIN = "123456";

 /** "Bearer <token>" for this student. */
 static String signIn(MockMvc mvc, CapturingMailer mailer, String id) throws Exception {
  MvcResult login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
   .content("{\"studentId\":\""+id+"\",\"pin\":\""+PIN+"\"}")).andReturn();
  if(login.getResponse().getStatus()==200) return "Bearer "+JsonPath.read(login.getResponse().getContentAsString(), "$.token");
  mvc.perform(post("/api/auth/request-code").contentType(MediaType.APPLICATION_JSON)
   .content("{\"studentId\":\""+id+"\",\"purpose\":\"register\"}")).andReturn();
  String code = mailer.lastCodeFor(id+"@siswa.um.edu.my");
  MvcResult reg = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
   .content("{\"studentId\":\""+id+"\",\"code\":\""+code+"\",\"pin\":\""+PIN+"\"}")).andReturn();
  if(reg.getResponse().getStatus()!=200) throw new AssertionError("register failed: "+reg.getResponse().getContentAsString());
  return "Bearer "+JsonPath.read(reg.getResponse().getContentAsString(), "$.token");
 }
}
