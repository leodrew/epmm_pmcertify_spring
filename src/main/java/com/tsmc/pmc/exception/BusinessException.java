package com.tsmc.pmc.exception;

/**
 * Domain-rule violation ??distinct from validation (input format) and DB error.
 * Maps to HTTP 422 in GlobalExceptionHandler.
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}