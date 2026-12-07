package com.firebreak.admin.internal.auth;

import com.firebreak.common.ValidationException;
import java.util.List;

/** Minimum rules for a new password. Length matters most; there are no composition rules. */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_LENGTH = 128;

    private PasswordPolicy() {}

    public static String validate(String password) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new ValidationException("Invalid password", List.of("password must be at least " + MIN_LENGTH + " characters"));
        }
        if (password.length() > MAX_LENGTH) {
            throw new ValidationException("Invalid password", List.of("password must be at most " + MAX_LENGTH + " characters"));
        }
        return password;
    }
}
