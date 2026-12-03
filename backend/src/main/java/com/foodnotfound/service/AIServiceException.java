package com.foodnotfound.service;

/** AI provider failure (not configured, timeout, HTTP error, empty answer). Callers always fall back to Java. */
public class AIServiceException extends RuntimeException {
 private static final long serialVersionUID = 1L;
 public AIServiceException(String message) { super(message); }
 public AIServiceException(String message, Throwable cause) { super(message, cause); }

 /**
  * The reason a student may read. Never the provider's response body, status code or key details:
  * those stay in the server log and the developer diagnostic.
  */
 public static String studentReason(Throwable error) {
  String m = error == null || error.getMessage() == null ? "" : error.getMessage();
  if(m.contains("not configured")) return "AI isn't set up on this server";
  if(m.contains("did not answer") || m.contains("timed out")) return "AI took too long to answer";
  if(m.contains("HTTP 429") || m.contains("HTTP 402")) return "AI is busy or out of quota right now";
  return "AI is unavailable right now";
 }
}
