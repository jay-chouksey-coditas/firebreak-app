package com.firebreak.timeline.internal.domain;

import com.firebreak.timeline.api.TimelineEntryView;
import java.util.Comparator;

/** Display order (invariant T1): occurredAt ascending, then sequence ascending. A back-dated entry is inserted in place. */
public final class EntryOrder {

    public static final Comparator<TimelineEntry> COMPARATOR =
            Comparator.comparing(TimelineEntry::occurredAt).thenComparingLong(TimelineEntry::sequence);

    public static final Comparator<TimelineEntryView> VIEW_COMPARATOR =
            Comparator.comparing(TimelineEntryView::occurredAt).thenComparingLong(TimelineEntryView::sequence);

    private EntryOrder() {}
}
