package com.firebreak.timeline.internal.domain;

import java.time.Duration;

/** The size and time limits of specs 3.1. Lengths count Unicode code points, so an emoji is one character. */
public final class EntryLimits {

    public static final int TITLE_MAX = 200;
    public static final int BODY_MAX = 10_000;
    public static final int ANNOTATION_MAX = 2_000;
    public static final int REASON_MAX = 2_000;
    public static final int EXCERPT_MAX = 500;
    public static final int PAYLOAD_MAX_BYTES = 16 * 1024;

    /** A manual entry may not lie further than this in the future (invariant T6). */
    public static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(1);
    /** A manual entry added more than this after it happened is back-dated (strictly more). */
    public static final Duration BACKDATED_AFTER = Duration.ofSeconds(60);

    public static final String REDACTED = "Redacted evidence";

    private EntryLimits() {}
}
