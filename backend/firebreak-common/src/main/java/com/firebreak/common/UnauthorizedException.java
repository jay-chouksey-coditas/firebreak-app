package com.firebreak.common;

/** The caller is not authenticated (or the credentials are wrong). Mapped to HTTP 401 by firebreak-app. */
public class UnauthorizedException extends FirebreakException {

    public static final String DEFAULT_CODE = "UNAUTHORIZED";

    public UnauthorizedException(String message) {
        super(DEFAULT_CODE, message);
    }

    public UnauthorizedException(String message, Throwable cause) {
        super(DEFAULT_CODE, message, cause);
    }

    protected UnauthorizedException(String code, String message, Throwable cause) {
        super(code, message, cause);
    }

    public static UnauthorizedException withCode(String code, String message) {
        return new UnauthorizedException(code, message, null);
    }
}
