package com.firebreak.timeline.api;

import java.time.Instant;
import java.util.Set;

/**
 * Which entries a read returns. Retracted entries and OTHER entries are hidden unless asked for; {@code types=OTHER} alone
 * still returns nothing without includeOther. With {@code changedSince} retracted entries are returned too, so a client
 * catching up can remove them. Both ends of the from/to window are inclusive.
 */
public record TimelineFilter(
        Set<TimelineEntryType> types,
        Set<Origin> origins,
        Instant from,
        Instant to,
        boolean includeRetracted,
        boolean includeOther,
        Instant changedSince) {

    public TimelineFilter {
        types = types == null ? Set.of() : Set.copyOf(types);
        origins = origins == null ? Set.of() : Set.copyOf(origins);
    }

    public static TimelineFilter defaults() {
        return new TimelineFilter(null, null, null, null, false, false, null);
    }

    public TimelineFilter withTypes(Set<TimelineEntryType> newTypes) {
        return new TimelineFilter(newTypes, origins, from, to, includeRetracted, includeOther, changedSince);
    }

    public TimelineFilter withOrigins(Set<Origin> newOrigins) {
        return new TimelineFilter(types, newOrigins, from, to, includeRetracted, includeOther, changedSince);
    }

    public TimelineFilter between(Instant newFrom, Instant newTo) {
        return new TimelineFilter(types, origins, newFrom, newTo, includeRetracted, includeOther, changedSince);
    }

    public TimelineFilter withRetracted(boolean include) {
        return new TimelineFilter(types, origins, from, to, include, includeOther, changedSince);
    }

    public TimelineFilter withOther(boolean include) {
        return new TimelineFilter(types, origins, from, to, includeRetracted, include, changedSince);
    }

    public TimelineFilter changedSince(Instant since) {
        return new TimelineFilter(types, origins, from, to, includeRetracted, includeOther, since);
    }
}
