package com.foodnotfound.service;
/** 409 - valid request that clashes with the current state (closed, full, duplicate...). */
public class ConflictException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public ConflictException(String message) { super("CONFLICT", message); }
 public ConflictException(String code, String message) { super(code, message); }
}
