package com.firebreak.admin.api.spi;

import java.util.List;
import java.util.Objects;

/** A message for the organisation's admins. */
public record AdminNotice(Kind kind, String summary, List<String> lines) {

    public enum Kind { SEATLESS_DIGEST, SEAT_WARNING, SCIM_ROLE_FALLBACK, BREAK_GLASS_LOGIN }

    public AdminNotice {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(summary, "summary");
        lines = List.copyOf(lines);
    }
}
