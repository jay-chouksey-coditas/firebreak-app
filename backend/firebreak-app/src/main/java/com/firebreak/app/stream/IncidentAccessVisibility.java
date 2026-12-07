package com.firebreak.app.stream;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.IncidentAccess;

/**
 * The stream's view of {@link IncidentAccess#canView}: a user may receive an incident message when the incident is
 * standard or the user is a member (FR-DEC-07). The check reads the database on every call, so a change of membership or
 * visibility takes effect on the next message. API keys and system components never receive incident-scoped messages: the
 * stream is a user-interface feed, and this is the fail-closed answer to the open question about key callers (ambiguity B).
 */
public class IncidentAccessVisibility implements IncidentVisibility {

    private final IncidentAccess access;

    public IncidentAccessVisibility(IncidentAccess access) {
        this.access = access;
    }

    @Override
    public boolean canView(OrgId org, Actor actor, IncidentId incident) {
        return actor instanceof Actor.UserActor user && access.canView(incident, user.userId());
    }
}
