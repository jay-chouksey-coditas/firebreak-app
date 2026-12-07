package com.firebreak.admin.internal.auth;

import com.firebreak.common.FirebreakException;

/** Too many attempts from one source. Answered with HTTP 429 by the admin web layer. */
public class RateLimitedException extends FirebreakException {

    public static final String CODE = "RATE_LIMITED";

    public RateLimitedException(String message) {
        super(CODE, message);
    }
}
