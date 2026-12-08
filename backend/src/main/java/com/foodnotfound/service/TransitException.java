package com.foodnotfound.service;

/**
 * A request the Live bus screen, the transit tools or the MCP server can't accept: an unknown line or stop, a
 * point outside Malaysia, a bus report with a missing level, too many reports today, voting on your own report.
 * It is a CarpoolException, so ApiExceptionHandler answers it as 400 with this plain message and the code.
 * Precondition: message is a sentence a student can act on. Postcondition: getCode() is "TRANSIT_INVALID".
 */
public class TransitException extends CarpoolException {
 private static final long serialVersionUID = 1L;
 public TransitException(String message) { super("TRANSIT_INVALID", message); }
}
