package com.firebreak.common;

import java.util.List;

public class ValidationException extends FirebreakException {

    public static final String DEFAULT_CODE = "VALIDATION_FAILED";

    private final List<String> details;

    public ValidationException(String message) {
        this(message, List.of());
    }

    public ValidationException(String message, List<String> details) {
        this(DEFAULT_CODE, message, details, null);
    }

    public ValidationException(String message, Throwable cause) {
        this(DEFAULT_CODE, message, List.of(), cause);
    }

    protected ValidationException(String code, String message, List<String> details, Throwable cause) {
        super(code, message, cause);
        this.details = List.copyOf(details);
    }

    public static ValidationException withCode(String code, String message, List<String> details) {
        return new ValidationException(code, message, details, null);
    }

    /** Per-field messages, in insertion order. */
    public List<String> details() {
        return details;
    }
}
