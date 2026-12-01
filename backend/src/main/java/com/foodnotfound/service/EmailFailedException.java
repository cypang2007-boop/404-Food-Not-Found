package com.foodnotfound.service;
/** 503 - #18 SMTP is set up but the verification email could not be sent (EMAIL_FAILED). No SMTP details leak. */
public class EmailFailedException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public EmailFailedException() { super("EMAIL_FAILED", "Couldn't send the email right now — try again in a minute"); }
}
