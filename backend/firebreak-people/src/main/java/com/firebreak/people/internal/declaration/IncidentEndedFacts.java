package com.firebreak.people.internal.declaration;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import java.util.UUID;

/** An incident left the active states (Resolved, Declined, later states: ended = true) or was reopened (ended = false). */
public record IncidentEndedFacts(UUID eventId, OrgId org, IncidentId incident, Actor actor, boolean ended, String reason) {
}
