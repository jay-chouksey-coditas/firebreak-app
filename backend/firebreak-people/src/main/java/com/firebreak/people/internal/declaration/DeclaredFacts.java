package com.firebreak.people.internal.declaration;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.util.Set;
import java.util.UUID;

/** What the declaration handler needs from IncidentDeclared, so it depends neither on the event type nor on a request. */
public record DeclaredFacts(UUID eventId, OrgId org, IncidentId incident, Actor actor, long number, String title, String severity, boolean restricted,
        Set<ServiceId> services) {

    public DeclaredFacts {
        services = services == null ? Set.of() : Set.copyOf(services);
    }
}
