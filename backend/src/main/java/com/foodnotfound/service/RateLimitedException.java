package com.foodnotfound.service;
/** 429 - chat spam (RATE_LIMITED) or PIN lockout (LOCKED). */
public class RateLimitedException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public RateLimitedException(String code, String message) { super(code, message); }

}
