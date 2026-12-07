package com.firebreak.common;

import java.util.Objects;

/**
 * Base of all expected application errors. Mapped to HTTP by firebreak-app; carries no HTTP types.
 * <p>
 * Each exception has a stable machine-readable {@link #code()} that ends up in {@link ApiError#code()}.
 * Each subtype has a default code; modules pass their own (for example {@code SEAT_LIMIT_FREE}) through
 * the subtype's {@code withCode} factory.
 */
public abstract class FirebreakException extends RuntimeException {

    private final String code;

    protected FirebreakException(String code, String message) {
        super(message);
        this.code = requireCode(code);
    }

    protected FirebreakException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = requireCode(code);
    }

    /** Stable, machine-readable error code (upper snake case by convention). */
    public String code() {
        return code;
    }

    private static String requireCode(String code) {
        Objects.requireNonNull(code, "code");
        if (code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        return code;
    }
}
