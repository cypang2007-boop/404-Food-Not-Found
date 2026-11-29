package com.foodnotfound.util;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** #97 our own JSON reader/writer (no Jackson in our code). */
class JsonTextTest {

 // ---------- reader ----------
 @Test void scalars() {
  assertEquals("hi", JsonText.parse("\"hi\"").text());
  assertTrue(JsonText.parse("true").asBool(false));
  assertFalse(JsonText.parse("false").asBool(true));
  assertTrue(JsonText.parse("null").isNull());
  assertEquals(42, JsonText.parse("42").asInt());
  assertEquals(-7, JsonText.parse("-7").asInt());
  assertEquals(0, JsonText.parse("0").asInt());
  assertEquals(3.25, JsonText.parse("3.25").asDouble(0), 1e-12);
  assertEquals(1500.0, JsonText.parse("1.5e3").asDouble(0), 1e-9);
  assertEquals(0.015, JsonText.parse("1.5E-2").asDouble(0), 1e-12);
  assertEquals("1.5e3", JsonText.parse("1.5e3").text()); // numbers keep their written form
  assertEquals(" x ", JsonText.parse("  \t\r\n \" x \"  \n").text());
 }

 @Test void integralVersusFraction() {
  assertTrue(JsonText.parse("4").isIntegral());
  assertFalse(JsonText.parse("4.5").isIntegral());
  assertFalse(JsonText.parse("4e2").isIntegral());
  assertEquals(-1, JsonText.parse("4.5").asInt(-1));            // 4.5 is not a whole number
  assertEquals(-1, JsonText.parse("99999999999").asInt(-1));    // too big for int
  assertEquals(12, JsonText.parse("\"12\"").asInt(-1));          // numbers written as strings still read
  assertEquals(-1, JsonText.parse("true").asInt(-1));
 }

 @Test void escapes() {
  assertEquals("a\"b\\c/d\be\ff\ng\rh\ti", JsonText.parse("\"a\\\"b\\\\c\\/d\\be\\ff\\ng\\rh\\ti\"").text());
  assertEquals("é", JsonText.parse("\"\\u00e9\"").text());
  assertEquals("é", JsonText.parse("\"\\u00E9\"").text());
  assertEquals("\u0000", JsonText.parse("\"\\u0000\"").text());
  assertEquals("😀", JsonText.parse("\"\\ud83d\\ude00\"").text());       // surrogate pair → one emoji
  assertEquals(2, JsonText.parse("\"\\ud83d\\ude00\"").text().length());
 }

 @Test void unicodeAsIs() {
  assertEquals("吃饭 拼车 😀 makan", JsonText.parse("\"吃饭 拼车 😀 makan\"").text());
  JsonText.Value v = JsonText.parse("{\"城市\":\"吉隆坡\",\"emoji\":\"🚗\"}");
  assertEquals("吉隆坡", v.get("城市").text());
  assertEquals("🚗", v.get("emoji").text());
 }

 @Test void nestedObjectsAndArrays() {
  JsonText.Value v = JsonText.parse("{\"a\":{\"b\":[1,{\"c\":\"deep\"},[true,null]]},\"empty\":{},\"none\":[]}");
  assertTrue(v.isObject());
  assertEquals(3, v.size());
  assertEquals("a", v.keyAt(0));
  assertEquals(3, v.get("a").get("b").size());
  assertEquals("deep", v.path("a.b[1].c").text());
  assertTrue(v.path("a.b[2][0]").asBool(false));
  assertTrue(v.path("a.b[2][1]").isNull());
  assertEquals(0, v.get("empty").size());
  assertTrue(v.get("none").isArray());
  assertEquals(0, v.get("none").size());
 }

 @Test void missingIsNeverNull() {
  JsonText.Value v = JsonText.parse("{\"a\":1}");
  assertTrue(v.get("nope").isMissing());
  assertTrue(v.get("nope").get("deeper").at(3).isMissing()); // chains never throw
  assertTrue(v.path("x[0].y").isMissing());
  assertTrue(v.at(5).isMissing());
  assertEquals("", v.get("nope").text());
  assertEquals("fb", v.get("nope").text("fb"));
  assertEquals("fb", JsonText.parse("{\"n\":null}").get("n").text("fb"));
  assertEquals("", v.text());  // an object has no text form
  assertTrue(JsonText.parse("[1]").get("a").isMissing());
 }

 @Test void duplicateKeyLastWins() {
  JsonText.Value v = JsonText.parse("{\"k\":1,\"k\":2}");
  assertEquals(1, v.size());
  assertEquals(2, v.get("k").asInt());
 }

 @Test void manyItemsGrowTheArrays() {
  StringBuilder sb = new StringBuilder("[");
  for(int i=0;i<1000;i++) { if(i>0) sb.append(','); sb.append(i); }
  JsonText.Value v = JsonText.parse(sb.append(']').toString());
  assertEquals(1000, v.size());
  assertEquals(999, v.at(999).asInt());
 }

 @Test void malformedInputThrows() {
  String[] bad = {
   "", "   ", "{", "}", "[", "[1,", "[1,]", "{\"a\":1,}", "{\"a\" 1}", "{a:1}", "{'a':1}", "\"abc", "\"a\nb\"",
   "\"\\x\"", "\"\\u12\"", "\"\\u12G4\"", "\"\\ud83d\"", "\"\\ude00\"", "\"\\ud83dx\"", "01", "-", "1.", ".5", "1e", "+1",
   "NaN", "Infinity", "tru", "nul", "{\"a\":1} extra", "[1] [2]", "{\"a\":1}}", "I think you should go to SS2 on Friday!", "```json\n{}\n```"
  };
  for(String b:bad) assertThrows(IllegalArgumentException.class, () -> JsonText.parse(b), "should reject: "+b);
  assertThrows(IllegalArgumentException.class, () -> JsonText.parse(null));
  assertNull(JsonText.parseOrNull("{broken"));
  assertNotNull(JsonText.parseOrNull("{}"));
 }

 @Test void limits() {
  String deep = "[".repeat(JsonText.MAX_DEPTH+1) + "]".repeat(JsonText.MAX_DEPTH+1);
  assertThrows(IllegalArgumentException.class, () -> JsonText.parse(deep));
  String ok = "[".repeat(JsonText.MAX_DEPTH) + "]".repeat(JsonText.MAX_DEPTH);
  assertTrue(JsonText.parse(ok).isArray());
  String huge = "\"" + "x".repeat(JsonText.MAX_LENGTH) + "\"";
  assertThrows(IllegalArgumentException.class, () -> JsonText.parse(huge));
 }

 @Test void asBoolVariants() {
  assertTrue(JsonText.parse("\"true\"").asBool(false));
  assertFalse(JsonText.parse("\"FALSE\"").asBool(true));
  assertTrue(JsonText.parse("1").asBool(false));
  assertFalse(JsonText.parse("0").asBool(true));
  assertTrue(JsonText.parse("\"maybe\"").asBool(true)); // unknown → fallback
  assertFalse(JsonText.parse("null").asBool(false));
 }

 // ---------- the shapes AiHelper reads ----------
 @Test void openAiStyleResponse() {
  String body = """
   {"id":"chatcmpl-1","object":"chat.completion","created":1764400000,"model":"ilmu-glm-5.3-flash",
    "choices":[{"index":0,"message":{"role":"assistant","content":"```json\\n{\\"destinationArea\\": \\"SS2\\", \\"preferredGroupSize\\": 4}\\n```"},"finish_reason":"stop"}],
    "usage":{"prompt_tokens":120,"completion_tokens":20,"total_tokens":140}}""";
  JsonText.Value root = JsonText.parse(body);
  String content = root.path("choices[0].message.content").text();
  assertTrue(content.startsWith("```json\n{"));
  assertEquals(140, root.path("usage.total_tokens").asInt());
  JsonText.Value inner = JsonText.parse(content.substring(8, content.length()-4));
  assertEquals("SS2", inner.get("destinationArea").text());
  assertEquals(4, inner.get("preferredGroupSize").asInt());
 }

 @Test void providerErrorShapes() {
  assertEquals("Incorrect API key provided", JsonText.parse("{\"error\":{\"message\":\"Incorrect API key provided\",\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}").path("error.message").text());
  JsonText.Value zhipu = JsonText.parse("{\"code\":401,\"msg\":\"令牌已过期\",\"success\":false}");
  assertEquals(401, zhipu.get("code").asInt());
  assertEquals("令牌已过期", zhipu.get("msg").text());
  assertFalse(zhipu.get("success").asBool(true));
  assertTrue(JsonText.parse("{\"error\":null}").get("error").isAbsent());
 }

 // ---------- writer ----------
 @Test void quoteEscapesEverythingDangerous() {
  assertEquals("\"plain\"", JsonText.quote("plain"));
  assertEquals("\"a\\\"b\\\\c\"", JsonText.quote("a\"b\\c"));
  assertEquals("\"\\n\\r\\t\\b\\f\"", JsonText.quote("\n\r\t\b\f"));
  assertEquals("\"\\u0001\\u001f\"", JsonText.quote("\u0001\u001f"));
  assertEquals("\"\\u2028\\u2029\"", JsonText.quote("\u2028\u2029"));
  assertEquals("\"吃饭 😀\"", JsonText.quote("吃饭 😀"));
  assertEquals("\"</script>\"", JsonText.quote("</script>"));
  assertEquals("null", JsonText.quote(null));
 }

 @Test void writerRoundTrips() {
  String tricky = "line1\nline2 \"quoted\" \\ back \u2028 吃 😀 \u0007";
  String json = new JsonText.Obj().put("s", tricky).put("n", 3).put("d", 0.2).put("b", true).put("nb", (Boolean) null)
   .put("nothing", (String) null).putIfNotNull("skipped", null)
   .put("arr", new JsonText.Arr().add("x").add(7).add(new JsonText.Obj().put("k","v")).addRaw("null"))
   .put("obj", new JsonText.Obj()).toString();
  JsonText.Value v = JsonText.parse(json);
  assertEquals(tricky, v.get("s").text());
  assertEquals(3, v.get("n").asInt());
  assertEquals(0.2, v.get("d").asDouble(0), 1e-12);
  assertTrue(v.get("b").asBool(false));
  assertTrue(v.get("nb").isNull());
  assertTrue(v.get("nothing").isNull());
  assertTrue(v.get("skipped").isMissing());   // putIfNotNull leaves the key out
  assertEquals("v", v.path("arr[2].k").text());
  assertTrue(v.path("arr[3]").isNull());
  assertEquals(0, v.get("obj").size());
  assertEquals("[]", new JsonText.Arr().toString());
  assertEquals("{}", new JsonText.Obj().toString());
  assertEquals("{\"d\":null}", new JsonText.Obj().put("d", Double.NaN).toString());
 }

 @Test void parsedValueWritesBack() {
  String src = "{\"a\":[1,2.5,\"x\\ny\",true,null,{}],\"b\":\"é😀\"}";
  JsonText.Value v = JsonText.parse(src);
  assertEquals(v.toString(), JsonText.parse(v.toString()).toString());
  assertEquals("x\ny", JsonText.parse(v.toString()).path("a[2]").text());
 }

 @Test void lenientParsingFindsJsonWrappedInAiProse() {
  JsonText.Value v = JsonText.parseObjectLenient("Sure! Here it is: {\"destinationArea\":\"SS2\",\"note\":\"a } in text\"} Hope that helps {not json}");
  assertNotNull(v);
  assertEquals("SS2", v.get("destinationArea").text());
  assertEquals("a } in text", v.get("note").text());
  assertEquals("SS2", JsonText.parseObjectLenient("{\"destinationArea\":\"SS2\"}").get("destinationArea").text());
  assertNull(JsonText.parseObjectLenient("no json here at all"));
  assertNull(JsonText.parseObjectLenient("{broken"));
 }
}
