package com.firebreak.people.api;

import java.time.Instant;
import java.util.List;

/** Who is on call for a service or team (FR-PPL-03). stale is true when answered from the cache. */
public record OnCallAnswer(String targetRef, OnCallSource source, List<OnCallResponder> responders, Instant fetchedAt, boolean stale,
        OnCallWarning warning) {

    public OnCallAnswer {
        responders = List.copyOf(responders);
    }
}
