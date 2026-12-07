package com.firebreak.people.api;

import java.util.List;

/** Optional message and direct channels; both may be null. Restricted incidents ignore the message (FR-DEC-07). */
public record PageOptions(String message, List<PageChannel> channels) {

    public static PageOptions none() {
        return new PageOptions(null, null);
    }
}
