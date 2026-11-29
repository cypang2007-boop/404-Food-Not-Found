package com.foodnotfound.service;
/** 422 - #15 message looks like it holds a phone/IC/email/bank number; the client must confirm. */
public class PersonalInfoException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public PersonalInfoException(String message) { super("PERSONAL_INFO", message); }

}
