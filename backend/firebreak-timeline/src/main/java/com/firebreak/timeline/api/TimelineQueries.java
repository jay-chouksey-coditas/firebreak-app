package com.firebreak.timeline.api;

import com.firebreak.common.IncidentId;
import java.util.List;
import java.util.Optional;

/** Reads for pir, reporting and the web layer. In-process callers enforce their own access checks (restricted incidents). */
public interface TimelineQueries {

    /** One page in display order (occurredAt, then sequence), with keyset cursor paging. */
    TimelinePage list(IncidentId id, TimelineFilter filter, PageRequest page);

    /** The whole ordered list, for the PIR pre-fill. */
    List<TimelineEntryView> listAll(IncidentId id, TimelineFilter filter);

    /** Empty when the entry does not exist or belongs to another incident. */
    Optional<TimelineEntryView> get(IncidentId id, TimelineEntryId entry);
}
