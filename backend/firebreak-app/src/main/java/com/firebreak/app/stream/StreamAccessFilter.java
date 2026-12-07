package com.firebreak.app.stream;

import com.firebreak.app.security.FirebreakAuthentication;
import com.firebreak.common.IncidentId;
import org.springframework.stereotype.Component;

/**
 * The per-message access check (NFR-08, FR-DEC-07). It runs for every message and every connection, on every node, so
 * a change of access (member removed, incident made restricted) takes effect on the next message.
 *
 * <ul>
 *   <li>Another tenant: never.
 *   <li>{@code incident:<id>} topic: the caller must be able to view that incident.
 *   <li>{@code org:<id>} topic: the caller must belong to that org; if the message is about an incident, the caller must
 *       also be able to view it, so restricted incidents do not leak through the org feed.
 * </ul>
 */
@Component
public class StreamAccessFilter {

    private final IncidentVisibility incidents;

    StreamAccessFilter(IncidentVisibility incidents) {
        this.incidents = incidents;
    }

    public boolean mayReceive(FirebreakAuthentication caller, PushMessage message) {
        if (!message.orgId().equals(caller.orgId())) {
            return false;
        }
        return switch (message.topic().kind()) {
            case INCIDENT -> canView(caller, message.topic().id());
            case ORG -> message.topic().id().equals(caller.orgId().value())
                    && (message.incidentId() == null || canView(caller, message.incidentId()));
        };
    }

    private boolean canView(FirebreakAuthentication caller, java.util.UUID incident) {
        return incidents.canView(caller.orgId(), caller.actor(), new IncidentId(incident));
    }
}
