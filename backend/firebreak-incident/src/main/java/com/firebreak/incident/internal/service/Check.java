package com.firebreak.incident.internal.service;

import com.firebreak.common.ConflictException;
import com.firebreak.common.ValidationException;
import java.time.Instant;
import java.util.List;

/** Input checks shared by the services. Failures are 400 {@link ValidationException}s naming the field. */
final class Check {

    static final int TITLE_MAX = 200;
    static final int NOTE_MAX = 2000;
    static final int REPORT_MAX = 5000;

    private Check() {}

    static ValidationException invalid(String detail) {
        return new ValidationException("Invalid request", List.of(detail));
    }

    /** A required text: trimmed, not blank, at most {@code max} code points. */
    static String required(String field, String value, int max) {
        if (value == null || value.isBlank()) {
            throw invalid(field + ": is required");
        }
        String t = value.trim();
        if (t.codePointCount(0, t.length()) > max) {
            throw invalid(field + ": must be at most " + max + " characters");
        }
        return t;
    }

    /** An optional text: null or blank becomes null; otherwise trimmed and limited. */
    static String optional(String field, String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String t = value.trim();
        if (t.codePointCount(0, t.length()) > max) {
            throw invalid(field + ": must be at most " + max + " characters");
        }
        return t;
    }

    static Instant notFuture(String field, Instant value, Instant now) {
        if (value != null && value.isAfter(now)) {
            throw invalid(field + ": must not be in the future");
        }
        return value;
    }

    /** Optimistic locking: the caller must have seen the current version. */
    static void version(long expected, long actual) {
        if (expected != actual) {
            throw ConflictException.withCode("VERSION_CONFLICT", "The incident was changed by someone else; reload and retry");
        }
    }
}
