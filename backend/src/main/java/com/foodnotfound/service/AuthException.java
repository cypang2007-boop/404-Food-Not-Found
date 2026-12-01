package com.foodnotfound.service;
/** 401 - no/invalid/expired token (AUTH_REQUIRED) or wrong PIN (WRONG_PIN). */
public class AuthException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public AuthException(String message) { super("AUTH_REQUIRED", message); }
 public AuthException(String code, String message) { super(code, message); }
}
