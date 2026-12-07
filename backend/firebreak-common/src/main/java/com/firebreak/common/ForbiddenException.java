package com.firebreak.common;

public class ForbiddenException extends FirebreakException {

    public static final String DEFAULT_CODE = "FORBIDDEN";

    public ForbiddenException(String message) {
        super(DEFAULT_CODE, message);
    }

    public ForbiddenException(String message, Throwable cause) {
        super(DEFAULT_CODE, message, cause);
    }

    protected ForbiddenException(String code, String message, Throwable cause) {
        super(code, message, cause);
    }

    public static ForbiddenException withCode(String code, String message) {
        return new ForbiddenException(code, message, null);
    }
}
