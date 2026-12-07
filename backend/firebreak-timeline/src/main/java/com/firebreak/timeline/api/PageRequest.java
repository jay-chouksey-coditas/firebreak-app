package com.firebreak.timeline.api;

import com.firebreak.common.ValidationException;
import java.util.List;

/** Cursor paging: an opaque cursor from the previous page (null for the first), a size of 1..200 and a direction. */
public record PageRequest(String cursor, int limit, boolean ascending) {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    public PageRequest {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ValidationException("Request is invalid", List.of("limit: must be between 1 and " + MAX_LIMIT));
        }
    }

    public static PageRequest first() {
        return new PageRequest(null, DEFAULT_LIMIT, true);
    }

    public static PageRequest first(int limit) {
        return new PageRequest(null, limit, true);
    }

    public PageRequest after(String nextCursor) {
        return new PageRequest(nextCursor, limit, ascending);
    }

    public PageRequest descending() {
        return new PageRequest(cursor, limit, false);
    }
}
