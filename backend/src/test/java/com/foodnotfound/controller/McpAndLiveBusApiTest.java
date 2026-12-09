package com.foodnotfound.controller;

import com.foodnotfound.service.TransitAnswerer;
import com.foodnotfound.service.assistant.TurnResult;
import com.foodnotfound.util.CapturingMailer;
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

/** The MCP server (JSON-RPC over HTTP), the Live bus API and the assistant's transit answers, with live data off. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(CapturingMailer.Config.class)
class McpAndLiveBusApiTest {
 @TempDir static Path dataDir;
 @DynamicPropertySource
 static void props(DynamicPropertyRegistry r) { r.add("carpool.data.dir", () -> dataDir.toString()); r.add("ai.api.key", () -> ""); }

 @Autowired MockMvc mvc;
 @Autowired CapturingMailer mailer;
 @Autowired TransitAnswerer transit;

 private static MockHttpServletRequestBuilder rpc(String body) { return post("/mcp").contentType(MediaType.APPLICATION_JSON).content(body); }

 @Test void mcpHandshakeListsTheToolsAndAnswersACall() throws Exception {
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}"))
   .andExpect(status().isOk())
   .andExpect(jsonPath("$.id").value(1))
   .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"))
   .andExpect(jsonPath("$.result.capabilities.tools").exists());
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")).andExpect(status().isAccepted());
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
   .andExpect(jsonPath("$.result.tools.length()").value(9))
   .andExpect(jsonPath("$.result.tools[*].name", hasItems("search_stations", "search_lines", "next_arrivals", "train_fare", "live_buses")))
   .andExpect(jsonPath("$.result.tools[0].annotations.readOnlyHint").value(true));
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"search_lines\",\"arguments\":{\"query\":\"T815\"}}}"))
   .andExpect(jsonPath("$.result.isError").value(false))
   .andExpect(jsonPath("$.result.content[0].text", containsString("T815")));
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"next_arrivals\",\"arguments\":{}}}"))
   .andExpect(jsonPath("$.result.isError").value(true)); // a missing argument is a tool error the model can read
 }

 @Test void mcpRejectsBadRequestsSafely() throws Exception {
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/delete\"}")).andExpect(jsonPath("$.error.code").value(-32601));
  mvc.perform(rpc("not json")).andExpect(jsonPath("$.error.code").value(-32700));
  mvc.perform(rpc("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"ping\"}").header("Origin", "https://evil.example"))
   .andExpect(status().isForbidden());
  mvc.perform(get("/mcp")).andExpect(status().isMethodNotAllowed());
 }

 @Test void liveBusApiWorksForGuestsAndReportingNeedsSignIn() throws Exception {
  mvc.perform(get("/api/bus/overview")).andExpect(status().isOk())
   .andExpect(jsonPath("$.timetable").value(true))
   .andExpect(jsonPath("$.feed.ok").value(false)) // live data is switched off in tests, and says so
   .andExpect(jsonPath("$.startPoints.length()").value(greaterThan(0)));
  mvc.perform(get("/api/bus/stops/near").param("lat", "3.1205").param("lon", "101.6544")).andExpect(status().isOk())
   .andExpect(jsonPath("$.length()").value(greaterThan(0)));
  mvc.perform(get("/api/bus/stops/near").param("lat", "51.5").param("lon", "-0.1")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/bus/routes/T815")).andExpect(status().isOk())
   .andExpect(jsonPath("$.route.name").value("T815"))
   .andExpect(jsonPath("$.directions.length()").value(greaterThan(0)));
  mvc.perform(get("/api/bus/stops/feeder:12000773/arrivals")).andExpect(status().isOk())
   .andExpect(jsonPath("$.stop.name", containsStringIgnoringCase("perniagaan")));
  mvc.perform(get("/api/bus/routes/NOPE999")).andExpect(status().isNotFound());
  // every live bus in a map area; a huge or foreign area is refused
  mvc.perform(get("/api/bus/live/area").param("south", "3.10").param("west", "101.63").param("north", "3.14").param("east", "101.68"))
   .andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
  mvc.perform(get("/api/bus/live/area").param("south", "2.5").param("west", "101.0").param("north", "3.5").param("east", "102.0")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/bus/live/area").param("south", "51.4").param("west", "-0.2").param("north", "51.5").param("east", "-0.1")).andExpect(status().isBadRequest());
  // road alerts: a huge or foreign area is refused (live data is off in tests, so a valid area gives an empty list)
  mvc.perform(get("/api/road/alerts").param("south", "3.10").param("west", "101.60").param("north", "3.13").param("east", "101.67"))
   .andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
  mvc.perform(get("/api/road/alerts").param("south", "2.0").param("west", "101.0").param("north", "3.0").param("east", "102.0")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/road/alerts").param("south", "51.4").param("west", "-0.2").param("north", "51.5").param("east", "-0.1")).andExpect(status().isBadRequest());
  // directions only for foot, bike or car
  mvc.perform(get("/api/bus/walk").param("fromLat", "3.12").param("fromLon", "101.65").param("toLat", "3.11").param("toLon", "101.61").param("mode", "plane"))
   .andExpect(status().isBadRequest());
  // a walk needs an end (a stop or a point in Malaysia)
  mvc.perform(get("/api/bus/walk").param("fromLat", "3.12").param("fromLon", "101.65")).andExpect(status().isBadRequest());
  mvc.perform(get("/api/bus/walk").param("fromLat", "3.12").param("fromLon", "101.65").param("toLat", "51.5").param("toLon", "-0.1"))
   .andExpect(status().isBadRequest());

  String report = "{\"type\":\"CROWD\",\"routeKey\":\"T815\",\"routeName\":\"made up\",\"value\":\"CROWDED\"}";
  mvc.perform(post("/api/bus/reports").contentType(MediaType.APPLICATION_JSON).content(report)).andExpect(status().isUnauthorized());
  String token = TestAuth.signIn(mvc, mailer, "26085001");
  mvc.perform(post("/api/bus/reports").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(report))
   .andExpect(status().isCreated())
   .andExpect(jsonPath("$.routeName").value("T815")) // the name comes from our data, not from the page
   .andExpect(jsonPath("$.routeKey").value("feeder:30000016")) // and so does the key
   .andExpect(jsonPath("$.mine").value(true));
 }

 @Test void aPlannedBusStepGetsOnlyBusesGoingThatWay() throws Exception {
  String line = mvc.perform(get("/api/bus/routes/T815")).andReturn().getResponse().getContentAsString();
  String from = com.jayway.jsonpath.JsonPath.read(line, "$.directions[0].stops[0].key");
  String to = com.jayway.jsonpath.JsonPath.read(line, "$.directions[0].stops[3].key");
  mvc.perform(get("/api/bus/step").param("route", "feeder:30000016").param("from", from).param("to", to)).andExpect(status().isOk())
   .andExpect(jsonPath("$.from.key").value(from))
   .andExpect(jsonPath("$.to.key").value(to))
   .andExpect(jsonPath("$.feedOk").value(false)) // live data is off in tests: timetable times only
   .andExpect(jsonPath("$.arrivals[*].routeKey", everyItem(is("feeder:30000016"))))
   .andExpect(jsonPath("$.arrivals[*].live", everyItem(is(false))))
   .andExpect(jsonPath("$.buses.length()").value(0))
   .andExpect(jsonPath("$.stops.length()").value(4)) // every stop the ride passes, for the map
   .andExpect(jsonPath("$.stops[0].key").value(from))
   .andExpect(jsonPath("$.stops[3].key").value(to));
  mvc.perform(get("/api/bus/step").param("route", "feeder:NOPE").param("from", from).param("to", to)).andExpect(status().isNotFound());
 }

 @Test void savedRoutesAreKeptPerStudentAndListedInSaved() throws Exception {
  String body = "{\"restaurantId\":\"R0001\",\"placeName\":\"SS2 | Poh Kong\",\"destinationArea\":\"SS2\",\"origin\":\"Universiti Malaya\","
   + "\"lines\":[\"Kelana Jaya Line\",\"T790\"],\"minutes\":49,\"fareSen\":290}";
  mvc.perform(post("/api/saved/routes").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
  String me = TestAuth.signIn(mvc, mailer, "26085002"), other = TestAuth.signIn(mvc, mailer, "26085003");
  String saved = mvc.perform(post("/api/saved/routes").header("Authorization", me).contentType(MediaType.APPLICATION_JSON).content(body))
   .andExpect(status().isCreated())
   .andExpect(jsonPath("$.placeName").value("SS2 | Poh Kong"))
   .andExpect(jsonPath("$.lines[1]").value("T790"))
   .andReturn().getResponse().getContentAsString();
  String id = com.jayway.jsonpath.JsonPath.read(saved, "$.id");
  mvc.perform(post("/api/saved/routes").header("Authorization", me).contentType(MediaType.APPLICATION_JSON).content(body))
   .andExpect(jsonPath("$.id").value(id)); // saving the same trip twice keeps one
  mvc.perform(get("/api/saved").header("Authorization", me)).andExpect(jsonPath("$.routes.length()").value(1));
  mvc.perform(get("/api/saved").header("Authorization", other)).andExpect(jsonPath("$.routes.length()").value(0));
  mvc.perform(delete("/api/saved/routes/" + id).header("Authorization", other)).andExpect(status().isNotFound()); // not theirs
  mvc.perform(post("/api/saved/routes").header("Authorization", me).contentType(MediaType.APPLICATION_JSON)
   .content("{\"placeName\":\"SS2\",\"lines\":[],\"minutes\":10}")).andExpect(status().isBadRequest());
  mvc.perform(delete("/api/saved/routes/" + id).header("Authorization", me)).andExpect(status().isOk());
  mvc.perform(get("/api/saved").header("Authorization", me)).andExpect(jsonPath("$.routes.length()").value(0));
 }

 @Test void theAssistantAnswersClearTransitQuestionsOnly() {
  TurnResult t = transit.answer("how often is the T815 bus?");
  assertNotNull(t);
  assertEquals("transit", t.intent);
  assertTrue(t.reply.contains("T815"), t.reply);
  assertTrue(t.reply.contains("data.gov.my"), "says where the answer came from");
  assertNull(transit.answer("find me a ride to SS2 tomorrow 7pm"), "carpool questions go to the normal assistant");
  assertNull(transit.answer("cheap nasi lemak near KK12"));
 }
}
