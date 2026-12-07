package com.firebreak.app.stream;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;

/**
 * Fail-closed default: with no incident access adapter wired nobody receives incident-scoped messages. Org-level
 * messages that are not about an incident still flow.
 */
public class DenyAllIncidentVisibility implements IncidentVisibility {

    @Override
    public boolean canView(OrgId org, Actor actor, IncidentId incident) {
        return false;
    }
}
