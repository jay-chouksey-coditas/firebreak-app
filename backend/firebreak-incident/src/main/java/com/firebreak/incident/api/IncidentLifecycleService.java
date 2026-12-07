package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import java.util.Set;

/** State changes and edits of a declared incident. Every write needs the {@code version} the caller last saw (stale: 409). */
public interface IncidentLifecycleService {

    /**
     * Moves between states, including re-open (reason required) and "Resolved - false alarm". POST_INCIDENT_REVIEW and
     * CLOSED cannot be requested here.
     */
    IncidentView transition(IncidentId id, IncidentState to, String reason, boolean falseAlarm, long version);

    /** RESOLVED to CLOSED when no PIR is required (decision C5); 409 otherwise. */
    IncidentView closeWithoutPir(IncidentId id, String note, long version);

    /** True when the current severity needs a PIR and the incident is not a false alarm (C5, L4). */
    boolean isPirRequired(IncidentId id);

    IncidentView changeSeverity(IncidentId id, SeverityId severity, String reason, long version);

    /** A null {@code typeId} clears the type. */
    IncidentView updateDetails(IncidentId id, String title, IncidentTypeId typeId, long version);

    IncidentView setAffectedServices(IncidentId id, Set<ServiceId> services, long version);

    IncidentView setVisibility(IncidentId id, Visibility visibility, long version);

    /** Only non-null detectedAt, mitigatedAt and resolvedAt are applied; declaredAt and closedAt cannot be corrected. */
    IncidentView correctTimestamps(IncidentId id, KeyTimestamps corrected, String reason, long version);

    /** RESOLVED to POST_INCIDENT_REVIEW. Called by pir; not reachable over REST. */
    IncidentView startReview(IncidentId id);

    /** POST_INCIDENT_REVIEW to CLOSED. Called by pir; not reachable over REST. */
    IncidentView close(IncidentId id);
}
