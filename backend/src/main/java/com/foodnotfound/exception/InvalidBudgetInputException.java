package com.foodnotfound.exception;

/** Signals an invalid budget or inconsistent recorded price range. */
public class InvalidBudgetInputException extends RuntimeException {
    public InvalidBudgetInputException(String message) { super(message); }
}
