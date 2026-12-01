package com.foodnotfound.model;
import com.foodnotfound.util.JsonText;

/**
 * #49 one error shape for every endpoint: {"error","code","groupId","matches"}, nulls omitted.
 * #97 written to JSON by hand with util.JsonText (toJson), not by a Jackson annotation.
 */
public record ErrorResponse(String error, String code, String groupId, MatchResult[] matches) {
 public ErrorResponse(String error) { this(error, null, null, null); }
 public ErrorResponse(String error, String code) { this(error, code, null, null); }

 /** {"error":...,"code":...} + "groupId" / "matches" only when they are not null. */
 public String toJson() {
  JsonText.Obj o = new JsonText.Obj().putIfNotNull("error", error).putIfNotNull("code", code).putIfNotNull("groupId", groupId);
  if(matches!=null) {
   JsonText.Arr arr = new JsonText.Arr();
   for(MatchResult m:matches) arr.add(m==null ? null : m.toJson());
   o.put("matches", arr);
  }
  return o.toString();
 }
}
