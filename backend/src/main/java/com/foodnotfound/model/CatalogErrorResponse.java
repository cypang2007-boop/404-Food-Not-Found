package com.foodnotfound.model;

/**
 * Plan Section 19 error shape: { errorCode, field, message }. Used by the
 * controller for 400 / 404 / 503 responses.
 */
public class CatalogErrorResponse {

    private String errorCode;
    private String field;
    private String message;

    public CatalogErrorResponse() {
    }

    /**
     * Precondition: errorCode non-empty; field may be "" (no single field at
     * fault); message explains the problem in one sentence.
     * Postcondition: the response holds all three values.
     */
    public CatalogErrorResponse(String errorCode, String field, String message) {
        this.errorCode = errorCode;
        this.field = field;
        this.message = message;
    }

    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String v) { this.errorCode = v; }
    public String getField() { return field; }
    public void setField(String v) { this.field = v; }
    public String getMessage() { return message; }
    public void setMessage(String v) { this.message = v; }
}
