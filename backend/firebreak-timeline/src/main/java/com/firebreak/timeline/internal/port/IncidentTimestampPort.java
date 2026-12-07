package com.firebreak.timeline.internal.port;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import java.time.Instant;
import java.util.Optional;

/**
 * The raw lifecycle timestamps of an incident, read from incident.api on every lifecycle event (specs 3.2, 6.3). incident
 * owns them; timeline never derives them when it can read them and never writes them.
 */
public interface IncidentTimestampPort {

    /** Any value may be null (not reached yet, or cleared by a re-open). */
    record RawTimestamps(Instant detectedAt, Instant declaredAt, Instant mitigatedAt, Instant resolvedAt) {

        public static RawTimestamps none() {
            return new RawTimestamps(null, null, null, null);
        }
    }

    /**
     * Empty when the incident cannot be read right now (no request context in an event listener, or the incident is hidden
     * from the caller): the caller then falls back to the values carried by the event. Any other failure is thrown, so the
     * listener transaction rolls back and the event is redelivered.
     */
    Optional<RawTimestamps> read(OrgId org, IncidentId incident);
}
