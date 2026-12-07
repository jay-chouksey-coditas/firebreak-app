package com.firebreak.timeline.internal.persistence;

import com.firebreak.common.ValidationException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;

/**
 * The opaque paging cursor: the (occurredAt, sequence) of the last entry of a page, which is the sort key of the timeline
 * (T1), so a page boundary inside a run of equal times never repeats or skips an entry. Microsecond precision, the
 * precision the database stores.
 */
public final class CursorCodec {

    public record Cursor(Instant occurredAt, long sequence) {
    }

    private static final String PREFIX = "v1";

    private CursorCodec() {}

    public static String encode(Instant occurredAt, long sequence) {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, occurredAt);
        String raw = PREFIX + "|" + micros + "|" + sequence;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    /** @throws ValidationException for anything that this class did not produce */
    public static Cursor decode(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 3 || !PREFIX.equals(parts[0])) {
                throw new IllegalArgumentException("shape");
            }
            return new Cursor(Instant.EPOCH.plus(Long.parseLong(parts[1]), ChronoUnit.MICROS), Long.parseLong(parts[2]));
        } catch (RuntimeException e) {
            throw new ValidationException("Request is invalid", List.of("cursor: is not a valid cursor"));
        }
    }
}
