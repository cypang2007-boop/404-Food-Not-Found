package com.foodnotfound.service;
/** 403 - signed in but not allowed (NOT_YOU, NOT_MEMBER, NOT_CREATOR). */
public class ForbiddenException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public ForbiddenException(String code, String message) { super(code, message); }

}
