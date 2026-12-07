package com.firebreak.people.internal.declaration;

import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.IncidentDeclared;
import com.firebreak.incident.api.events.IncidentStateChanged;
import com.firebreak.people.internal.port.IncidentPort;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Translates the two incident events people reacts to into facts for the handlers (specs 6). Only IncidentDeclared and
 * IncidentStateChanged are consumed: user deactivation and org role changes need no reaction here (G-15, open item). Runs
 * after the publisher committed, without a request; the handlers are idempotent so a redelivery changes nothing.
 */
@Component
class IncidentEventListeners {

    private final DeclarationHandler declaration;
    private final IncidentEndHandler end;
    private final IncidentPort incidents;

    IncidentEventListeners(DeclarationHandler declaration, IncidentEndHandler end, IncidentPort incidents) {
        this.declaration = declaration;
        this.end = end;
        this.incidents = incidents;
    }

    @ApplicationModuleListener
    void on(IncidentDeclared e) {
        // severity key and title are read live when incident.api answers; the event alone is enough otherwise
        java.util.Optional<IncidentPort.IncidentInfo> info;
        try {
            info = incidents.incident(e.incidentId());
        } catch (RuntimeException ex) {
            // no request here: where incident.api needs one, the event alone has to do
            info = java.util.Optional.empty();
        }
        String severity = info.map(IncidentPort.IncidentInfo::severity).orElse("unknown");
        String title = info.map(IncidentPort.IncidentInfo::title).orElse(e.title());
        declaration.handle(new DeclaredFacts(e.eventId(), e.orgId(), e.incidentId(), e.actor(), e.number(), title, severity,
                e.visibility() == Visibility.RESTRICTED, e.affectedServiceIds()));
    }

    @ApplicationModuleListener
    void on(IncidentStateChanged e) {
        boolean ended = endedState(e.to());
        if (!ended && !e.reopened()) {
            return;
        }
        end.handle(new IncidentEndedFacts(e.eventId(), e.orgId(), e.incidentId(), e.actor(), ended && !e.reopened(), e.reason()));
    }

    static boolean endedState(IncidentState s) {
        return s == IncidentState.RESOLVED || s == IncidentState.POST_INCIDENT_REVIEW || s == IncidentState.CLOSED
                || s == IncidentState.DECLINED;
    }
}
