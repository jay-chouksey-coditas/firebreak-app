package com.firebreak.people.api;

/** Page lifecycle (specs 3.4). */
public enum PageState {
    TRIGGERED, DISPATCHED, ACKNOWLEDGED, UNACKNOWLEDGED, FAILED, CANCELLED
}
