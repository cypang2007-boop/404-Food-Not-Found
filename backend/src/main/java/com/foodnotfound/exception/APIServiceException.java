package com.foodnotfound.exception;

/**
 * Thrown when an external HTTP API call fails: HTTP error (429/504 after retries),
 * timeout, empty reply, or a malformed error body ("runtime error"/"rate_limited").
 *
 * Plan Section 6.3: the pipeline retries with backoff, then keeps the last good
 * file; at runtime search still works with liveDetails unavailable. Never
 * swallow this silently — catch it and degrade visibly.
 */
public class APIServiceException extends RuntimeException {

    public APIServiceException(String message) {
        super(message);
    }

    public APIServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
