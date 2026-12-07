package com.firebreak.timeline.api;

/** What a timeline entry is about (specs 3.1). Manual entries are always NOTE (invariant T8). */
public enum TimelineEntryType {
    STATE_CHANGE, SEVERITY_CHANGE, ROLE_CHANGE, PAGE, UPDATE, ACTION, NOTE, EVIDENCE, ALERT, PINNED_MESSAGE, OTHER
}
