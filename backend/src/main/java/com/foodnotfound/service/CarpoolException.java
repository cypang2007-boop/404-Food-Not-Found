package com.foodnotfound.service;
import com.foodnotfound.model.MatchResult;

/** #98 base of the carpool/auth exception family; `code` is the machine-readable error code. */
public class CarpoolException extends RuntimeException {
 private static final long serialVersionUID = 1L;
 private final String code;
 private String groupId;          // DUPLICATE_GROUP / TIME_CONFLICT point at the clashing group
 private MatchResult[] matches;   // MATCHES_EXIST carries the groups the user could join instead
 public CarpoolException(String code, String message) { super(message); this.code=code; }
 public String getCode(){return code;}
 public String getGroupId(){return groupId;}
 public MatchResult[] getMatches(){return matches;}
 public CarpoolException withGroupId(String id){ groupId=id; return this; }
 public CarpoolException withMatches(MatchResult[] m){ matches=m; return this; }
}
