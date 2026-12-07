package com.firebreak.common;

public class ConflictException extends FirebreakException {

    public static final String DEFAULT_CODE = "CONFLICT";

    public ConflictException(String message) {
        super(DEFAULT_CODE, message);
    }

    public ConflictException(String message, Throwable cause) {
        super(DEFAULT_CODE, message, cause);
    }

    protected ConflictException(String code, String message, Throwable cause) {
        super(code, message, cause);
    }

    public static ConflictException withCode(String code, String message) {
        return new ConflictException(code, message, null);
    }
}
