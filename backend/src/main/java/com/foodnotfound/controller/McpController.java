package com.foodnotfound.controller;

import com.foodnotfound.service.BusReports;
import com.foodnotfound.service.LiveBusService;
import com.foodnotfound.service.TransitNetwork;
import com.foodnotfound.service.TransitTools;
import com.foodnotfound.util.JsonText;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * An MCP server (Model Context Protocol) for Rapid KL transit, so AI clients such as Claude Desktop can ask our
 * checked data: stations, lines, nearby stops, next arrivals, live buses, train fares, weather and students'
 * bus reports. Written by hand in Java (JSON-RPC 2.0 over HTTP, the "Streamable HTTP" transport answering with
 * plain JSON). JSON is read and written with our own util.JsonText: no JSON library. Each tool answers in text
 * (MCP's "content"); the same TransitTools power the Plan screen and the assistant.
 *
 * Connect a client to POST http://localhost:8080/mcp. Read-only and anonymous: no tool can change anything or
 * see any student's data. Safety: browsers from other websites are refused (Origin check, against DNS
 * rebinding), and each caller gets at most RATE_PER_MIN calls a minute.
 */
@RestController
public class McpController {
 static final String[] VERSIONS = {"2025-06-18", "2025-03-26", "2024-11-05"};
 static final int RATE_PER_MIN = 120;

 private final TransitTools tools;
 private final TransitNetwork net;
 private final LiveBusService live;
 private final BusReports reports;

 // rate limit: caller address and the minute window (plain arrays, oldest replaced)
 private final String[] rlCaller = new String[256];
 private final long[] rlWindow = new long[256];
 private final int[] rlCount = new int[256];
 private int rlNext;

 public McpController(TransitTools tools, TransitNetwork net, LiveBusService live, BusReports reports) {
  this.tools = tools; this.net = net; this.live = live; this.reports = reports;
 }

 /** Streamable HTTP lets servers offer a GET event stream; this one answers every request directly. */
 @GetMapping("/mcp")
 public ResponseEntity<String> noStream() { return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(""); }

 /**
  * One JSON-RPC request. Precondition: none (anything can arrive). Postcondition: a JSON-RPC answer, an error
  * object for bad input, or 202 with no body for a notification. Never throws.
  */
 @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
 public ResponseEntity<String> handle(@RequestBody(required = false) String body, HttpServletRequest http) {
  String origin = http.getHeader("Origin");
  if (origin != null && !allowedOrigin(origin)) return ResponseEntity.status(HttpStatus.FORBIDDEN).body(error(null, -32600, "Origin not allowed"));
  if (!allow(http.getRemoteAddr())) return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(error(null, -32000, "Too many requests: wait a minute"));
  JsonText.Value req = JsonText.parseOrNull(body == null ? "" : body);
  if (req == null) return ResponseEntity.ok(error(null, -32700, "Parse error"));
  if (!req.isObject() || !"2.0".equals(req.get("jsonrpc").text()) || !req.get("method").isString())
   return ResponseEntity.ok(error(req.isObject() ? req.get("id") : null, -32600, "Invalid request"));
  JsonText.Value id = req.get("id");
  String method = req.get("method").text();
  if (id.isAbsent()) return ResponseEntity.accepted().build(); // a notification (e.g. notifications/initialized): no answer
  JsonText.Value params = req.get("params");
  return switch (method) {
   case "initialize" -> ResponseEntity.ok(result(id, initialize(params)));
   case "ping" -> ResponseEntity.ok(result(id, "{}"));
   case "tools/list" -> ResponseEntity.ok(result(id, toolList()));
   case "tools/call" -> ResponseEntity.ok(call(id, params));
   default -> ResponseEntity.ok(error(id, -32601, "Method not found: " + method));
  };
 }

 static boolean allowedOrigin(String origin) {
  String o = origin.toLowerCase();
  return o.startsWith("http://localhost") || o.startsWith("http://127.0.0.1") || o.startsWith("https://localhost") || o.equals("null");
 }
 private synchronized boolean allow(String caller) {
  long minute = System.currentTimeMillis() / 60_000;
  for (int i = 0; i < rlCaller.length; i++) {
   if (caller != null && caller.equals(rlCaller[i])) {
    if (rlWindow[i] != minute) { rlWindow[i] = minute; rlCount[i] = 0; }
    return ++rlCount[i] <= RATE_PER_MIN;
   }
  }
  rlCaller[rlNext] = caller; rlWindow[rlNext] = minute; rlCount[rlNext] = 1;
  rlNext = (rlNext + 1) % rlCaller.length;
  return true;
 }

 private String initialize(JsonText.Value params) {
  String asked = params.get("protocolVersion").text("");
  String version = VERSIONS[0];
  for (String v : VERSIONS) if (v.equals(asked)) version = v;
  return new JsonText.Obj()
   .put("protocolVersion", version)
   .put("capabilities", new JsonText.Obj().put("tools", new JsonText.Obj().put("listChanged", false)))
   .put("serverInfo", new JsonText.Obj().put("name", "404-food-not-found-rapidkl").put("title", "Rapid KL transit (404 Food Not Found)").put("version", "1.0.0"))
   .put("instructions", "Rapid KL stations, lines, arrivals, live buses, train fares and Kuala Lumpur weather from official open data "
    + "(Prasarana GTFS via data.gov.my, MyRapid fares, MET Malaysia). Search a stop or line first to get its key "
    + "(e.g. 'feeder:12000773' for a stop, 'feeder:30000016' for line T815), then ask for arrivals or line info. Live positions exist for buses only, not trains. "
    + "Crowding comes only from students' reports. Never invent times, fares or crowding that a tool did not return.")
   .toString();
 }

 // ---------------------------------------------------------------- tools
 /** One input of a tool: name, JSON type, description, required or not. */
 private record Prop(String name, String type, String description, boolean required) {}

 /** A tool's description for tools/list (read-only, closed world). */
 private static String tool(String name, String title, String description, Prop... props) {
  JsonText.Obj properties = new JsonText.Obj();
  JsonText.Arr required = new JsonText.Arr();
  for (Prop p : props) {
   properties.put(p.name(), new JsonText.Obj().put("type", p.type()).put("description", p.description()));
   if (p.required()) required.add(p.name());
  }
  return new JsonText.Obj().put("name", name).put("title", title).put("description", description)
   .put("inputSchema", new JsonText.Obj().put("type", "object").put("properties", properties).put("required", required))
   .put("annotations", new JsonText.Obj().put("readOnlyHint", true).put("openWorldHint", false))
   .toString();
 }

 private String toolList() {
  Prop limit = new Prop("limit", "integer", "At most this many results (1-25, default 10)", false);
  Prop line = new Prop("line", "string", "Line number, name or key", true);
  JsonText.Arr list = new JsonText.Arr()
   .addRaw(tool("search_stations", "Find stations and stops", "Find Rapid KL train stations and bus stops by name or code. Returns each stop's key, mode, lines and step-free (OKU) access when known.",
    new Prop("query", "string", "Part of the name or code, e.g. 'Universiti', 'KL Sentral', 'PJ785'", true), limit))
   .addRaw(tool("search_lines", "Find lines", "Find Rapid KL bus, feeder bus and train lines by number or name, e.g. 'T789', '300', 'Kelana Jaya'.",
    new Prop("query", "string", "Line number or name", true), limit))
   .addRaw(tool("stops_near", "Stops near a point", "Rapid KL stops and stations near a latitude/longitude, nearest first, with walking minutes.",
    new Prop("latitude", "number", "Latitude, e.g. 3.1205", true), new Prop("longitude", "number", "Longitude, e.g. 101.6544", true),
    new Prop("radius_m", "integer", "Search radius in metres (50-3000, default 800)", false)))
   .addRaw(tool("next_arrivals", "Next arrivals at a stop", "The next buses or trains at a stop: live bus ETAs (with stops away and delay) and timetable times, clearly marked.",
    new Prop("stop_key", "string", "The stop key from search_stations or stops_near, e.g. 'feeder:12000321'", true),
    new Prop("limit", "integer", "At most this many arrivals (1-30, default 10)", false)))
   .addRaw(tool("line_info", "Line details", "A line's directions, stops, first and last bus or train, frequency now, live bus count, detected disruptions and students' crowding reports.",
    new Prop("line", "string", "Line number, name or key, e.g. 'T789' or 'bus:U2220'", true)))
   .addRaw(tool("live_buses", "Live buses on a line", "Where each bus on a line is now: GPS status (live / last seen / unavailable), delay, next stop and whether it seems stuck or off route.", line))
   .addRaw(tool("train_fare", "Train fare", "The MyRapid train fare between two Rapid KL stations (cash, cashless, concession) when it has been saved, with the date it was checked.",
    new Prop("from", "string", "Station code or name, e.g. 'KJ19' or 'Universiti'", true), new Prop("to", "string", "Station code or name, e.g. 'KL Sentral'", true)))
   .addRaw(tool("weather_now", "Weather in Kuala Lumpur", "MET Malaysia's forecast for Kuala Lumpur now and today, active warnings, and walking advice when rain is expected."))
   .addRaw(tool("bus_reports", "Students' bus reports", "Recent reports from UM students about a line or stop (crowding, skipped stops, cleanliness, safety, stop condition), with how many others confirmed or disputed each. Reporters stay anonymous.",
    new Prop("line", "string", "Line number, name or key (or give stop_key)", false), new Prop("stop_key", "string", "Stop key (or give line)", false)));
  return new JsonText.Obj().put("tools", list).toString();
 }

 /** Runs one tool. A tool problem (bad argument, unknown stop) is a tool error the model can read, not a crash. */
 private String call(JsonText.Value id, JsonText.Value params) {
  String name = params.get("name").text("");
  JsonText.Value a = params.get("arguments");
  try {
   return switch (name) {
    case "search_stations" -> toolResult(id, tools.text(tools.searchStops(need(a, "query"), a.get("limit").asInt(10))));
    case "search_lines" -> toolResult(id, tools.text(tools.searchRoutes(need(a, "query"), a.get("limit").asInt(10))));
    case "stops_near" -> {
     if (!a.get("latitude").isNumber() || !a.get("longitude").isNumber()) throw new com.foodnotfound.service.TransitException("latitude and longitude are required numbers");
     double lat = a.get("latitude").asDouble(0), lon = a.get("longitude").asDouble(0);
     if (!(lat > 1 && lat < 7.5 && lon > 99 && lon < 120)) throw new com.foodnotfound.service.TransitException("That point is not in Malaysia");
     yield toolResult(id, tools.text(tools.nearby(lat, lon, a.get("radius_m").asInt(800), 12)));
    }
    case "next_arrivals" -> { TransitTools.StopArrivals s = tools.arrivals(need(a, "stop_key"), a.get("limit").asInt(10), null);
     yield s == null ? toolError(id, "Unknown stop key. Use search_stations first.") : toolResult(id, tools.text(s)); }
    case "line_info" -> { TransitTools.RouteDetail d = tools.route(need(a, "line"), null);
     yield d == null ? toolError(id, "Unknown line. Use search_lines first.") : toolResult(id, tools.text(d)); }
    case "live_buses" -> { int r = net.routeByName(need(a, "line"));
     if (r < 0) yield toolError(id, "Unknown line. Use search_lines first.");
     LiveBusService.LiveBus[] b = live.buses(r, -1);
     yield toolResult(id, tools.text(b)); }
    case "train_fare" -> toolResult(id, tools.text(tools.fare(need(a, "from"), need(a, "to"))));
    case "weather_now" -> toolResult(id, tools.text(tools.weather()));
    case "bus_reports" -> {
     String line = a.get("line").text(""), stop = a.get("stop_key").text("");
     if (line.isBlank() && stop.isBlank()) throw new com.foodnotfound.service.TransitException("Give line or stop_key");
     String routeKey = null;
     if (!line.isBlank()) { int r = net.routeByName(line); if (r < 0) yield toolError(id, "Unknown line."); routeKey = net.route(r).key(); }
     BusReports.View[] v = reports.recent(routeKey, stop.isBlank() ? null : stop, 24, 20, null);
     BusReports.Crowd crowd = routeKey == null ? null : reports.crowd(routeKey);
     StringBuilder b = new StringBuilder();
     if (crowd != null && crowd.level() != null) b.append("Crowding (last 45 min): ").append(crowd.level().toLowerCase()).append(" from ").append(crowd.reports()).append(" report(s).\n");
     if (v.length == 0) b.append("No reports in the last 24 hours.");
     for (BusReports.View x : v) b.append("- ").append(x.at().replace('T', ' ')).append(" ").append(x.type().toLowerCase().replace('_', ' '))
      .append(x.value().isBlank() ? "" : " " + x.value().toLowerCase()).append(x.stopName().isBlank() ? "" : " at " + x.stopName())
      .append(x.note().isBlank() ? "" : ": " + x.note()).append(" (").append(x.confirms()).append(" confirmed, ").append(x.disputes()).append(" disputed)\n");
     yield toolResult(id, b.toString().trim());
    }
    default -> error(id, -32602, "Unknown tool: " + name);
   };
  } catch (com.foodnotfound.service.TransitException e) {
   return toolError(id, e.getMessage());
  } catch (RuntimeException e) {
   return toolError(id, "The transit data is unavailable right now.");
  }
 }

 private static String need(JsonText.Value a, String key) {
  String v = a.get(key).text("").strip();
  if (v.isEmpty()) throw new com.foodnotfound.service.TransitException(key + " is required");
  if (v.length() > 100) throw new com.foodnotfound.service.TransitException(key + " is too long");
  return v;
 }

 /** {"jsonrpc":"2.0","id":...,"result":...}; the id is echoed exactly as it came (number or text). */
 private static String result(JsonText.Value id, String resultJson) {
  return new JsonText.Obj().put("jsonrpc", "2.0").putRaw("id", id.toString()).putRaw("result", resultJson).toString();
 }
 private static String toolAnswer(JsonText.Value id, String text, boolean isError) {
  JsonText.Arr content = new JsonText.Arr().add(new JsonText.Obj().put("type", "text").put("text", text));
  return result(id, new JsonText.Obj().put("content", content).put("isError", isError).toString());
 }
 private static String toolResult(JsonText.Value id, String text) { return toolAnswer(id, text, false); }
 private static String toolError(JsonText.Value id, String message) { return toolAnswer(id, message, true); }
 private static String error(JsonText.Value id, int code, String message) {
  return new JsonText.Obj().put("jsonrpc", "2.0").putRaw("id", id == null || id.isAbsent() ? "null" : id.toString())
   .put("error", new JsonText.Obj().put("code", code).put("message", message)).toString();
 }
}
