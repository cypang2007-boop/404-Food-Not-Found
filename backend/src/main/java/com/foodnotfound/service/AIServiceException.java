package com.foodnotfound.service;

/** AI provider failure (not configured, timeout, HTTP error, empty answer). Callers always fall back to Java. */
public class AIServiceException extends RuntimeException {
 private static final long serialVersionUID = 1L;
 public AIServiceException(String message) { super(message); }
 public AIServiceException(String message, Throwable cause) { super(message, cause); }
}
