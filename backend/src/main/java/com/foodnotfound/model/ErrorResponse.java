package com.foodnotfound.model;
import com.foodnotfound.util.JsonText;

/**
 * #49 one error shape for every endpoint: {"error","code","groupId","matches","triesLeft","retryAfterSeconds"},
 * nulls omitted. triesLeft (wrong PIN / code) and retryAfterSeconds (locked, code cooldown) let the page say
 * "2 tries left" or count down without reading the message text.
 * #97 written to JSON by hand with util.JsonText (toJson), not by a Jackson annotation.
 */
public record ErrorResponse(String error, String code, String groupId, MatchResult[] matches,
                            Integer triesLeft, Integer retryAfterSeconds) {
 public ErrorResponse(String error) { this(error, null, null, null, null, null); }
 public ErrorResponse(String error, String code) { this(error, code, null, null, null, null); }
 public ErrorResponse(String error, String code, String groupId, MatchResult[] matches) { this(error, code, groupId, matches, null, null); }

 /** {"error":...,"code":...} + "groupId" / "matches" only when they are not null. */
 public String toJson() {
  JsonText.Obj o = new JsonText.Obj().putIfNotNull("error", error).putIfNotNull("code", code).putIfNotNull("groupId", groupId);
  if(matches!=null) {
   JsonText.Arr arr = new JsonText.Arr();
   for(MatchResult m:matches) arr.add(m==null ? null : m.toJson());
   o.put("matches", arr);
  }
  if(triesLeft!=null) o.put("triesLeft", triesLeft.longValue());
  if(retryAfterSeconds!=null) o.put("retryAfterSeconds", retryAfterSeconds.longValue());
  return o.toString();
 }
}
