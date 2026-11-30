package com.foodnotfound.exception;

/**
 * Thrown when a search request carries an invalid value (unknown category or
 * zone ID, radius out of range, bad coordinates) or requests a filter Phase 4
 * does not support (dish/meal types: evidence not collected yet).
 *
 * Carries an errorCode and the offending field so the controller can answer
 * HTTP 400 with the plan Section 19 error shape.
 */
public class InvalidPreferenceException extends RuntimeException {

    private final String errorCode;
    private final String field;

    /**
     * Precondition: errorCode and field non-empty; message explains the problem.
     * Postcondition: the exception carries all three values.
     */
    public InvalidPreferenceException(String errorCode, String field, String message) {
        super(message);
        this.errorCode = errorCode;
        this.field = field;
    }

    public String getErrorCode() { return errorCode; }
    public String getField() { return field; }
}
