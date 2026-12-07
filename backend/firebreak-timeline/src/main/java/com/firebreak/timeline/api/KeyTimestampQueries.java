package com.firebreak.timeline.api;

import com.firebreak.common.IncidentId;

/** Key timestamps for pir and reporting. Callers enforce their own access checks. */
public interface KeyTimestampQueries {

    /** All-null values for an incident that has no timestamps yet (a triage item, or nothing recorded). */
    KeyTimestamps get(IncidentId id);
}
