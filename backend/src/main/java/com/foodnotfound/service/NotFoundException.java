package com.foodnotfound.service;
/** 404 - unknown group, message or route. */
public class NotFoundException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public NotFoundException(String message) { super("NOT_FOUND", message); }
 public NotFoundException(String code, String message) { super(code, message); }
}
