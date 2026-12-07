package com.firebreak.catalog.internal.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/** Runbook URLs must be absolute http(s) URLs with a host (NFR-06): no javascript:, data:, file:, relative links. */
public final class RunbookUrlPolicy {

    public static final int MAX_LENGTH = 2048;

    private RunbookUrlPolicy() {}

    /** @return the problem, or empty when the URL is acceptable */
    public static Optional<String> problem(String url) {
        if (url == null || url.isEmpty()) {
            return Optional.of("must not be empty");
        }
        if (url.length() > MAX_LENGTH) {
            return Optional.of("must be at most " + MAX_LENGTH + " characters");
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                return Optional.of("must not contain spaces or control characters");
            }
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return Optional.of("must be a valid absolute http or https URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.toLowerCase(Locale.ROOT).equals("http") || scheme.toLowerCase(Locale.ROOT).equals("https"))) {
            return Optional.of("must be an absolute http or https URL");
        }
        String host = uri.getHost() != null ? uri.getHost() : uri.getAuthority();
        if (host == null || host.isBlank()) {
            return Optional.of("must include a host");
        }
        return Optional.empty();
    }
}
