package com.foodnotfound.service;
/** 410 - #18 the email code expired, was used up, or had too many wrong tries (CODE_EXPIRED): request a new one. */
public class CodeExpiredException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public CodeExpiredException(String message) { super("CODE_EXPIRED", message); }
}
