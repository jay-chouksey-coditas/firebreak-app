package com.firebreak.common;

import java.util.List;

/** REST error body. Never carries stack traces, class names or causes. */
public record ApiError(String code, String message, List<String> details, String traceId) {

    public ApiError {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        details = details == null ? List.of() : List.copyOf(details);
    }
}
