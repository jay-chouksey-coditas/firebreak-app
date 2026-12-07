package com.firebreak.timeline.api;

import java.util.List;

/** One page of entries in display order; nextCursor is null on the last page. */
public record TimelinePage(List<TimelineEntryView> items, String nextCursor) {

    public TimelinePage {
        items = List.copyOf(items);
    }
}
