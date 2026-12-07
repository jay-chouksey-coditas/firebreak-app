package com.firebreak.common;

public class NotFoundException extends FirebreakException {

    public static final String DEFAULT_CODE = "NOT_FOUND";

    public NotFoundException(String message) {
        super(DEFAULT_CODE, message);
    }

    public NotFoundException(String message, Throwable cause) {
        super(DEFAULT_CODE, message, cause);
    }

    protected NotFoundException(String code, String message, Throwable cause) {
        super(code, message, cause);
    }

    public static NotFoundException withCode(String code, String message) {
        return new NotFoundException(code, message, null);
    }
}
