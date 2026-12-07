package com.firebreak.app.web;

import java.util.regex.Pattern;

/**
 * Last line of defence for text that goes into an error body (NFR-06): masks bearer tokens, provider-style secrets
 * ({@code sk_live_...}, {@code fbk_...}), long unbroken hex/base64 strings and email addresses. Ids written as
 * hyphenated UUIDs are left alone.
 */
public final class ApiErrorSanitizer {

    static final String MASK = "[redacted]";

    private static final Pattern BEARER = Pattern.compile("(?i)\\bbearer\\s+\\S+");
    private static final Pattern PREFIXED = Pattern.compile("\\b(?:sk|pk|rk|fbk|ghp|gho|xox[a-z])_[A-Za-z0-9_\\-]{4,}");
    private static final Pattern LONG_TOKEN = Pattern.compile("(?<![A-Za-z0-9+/=])[A-Za-z0-9+/=]{32,}(?![A-Za-z0-9+/=])");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");

    private ApiErrorSanitizer() {}

    public static String sanitize(String text) {
        if (text == null) {
            return null;
        }
        String s = BEARER.matcher(text).replaceAll(MASK);
        s = PREFIXED.matcher(s).replaceAll(MASK);
        s = EMAIL.matcher(s).replaceAll(MASK);
        return LONG_TOKEN.matcher(s).replaceAll(MASK);
    }
}
