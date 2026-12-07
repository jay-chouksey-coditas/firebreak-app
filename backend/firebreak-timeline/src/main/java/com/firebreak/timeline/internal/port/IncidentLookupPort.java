package com.firebreak.timeline.internal.port;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;

/** Whether an incident exists in an organisation, for the entry points that carry an organisation (pins from integrations). */
public interface IncidentLookupPort {

    boolean exists(OrgId org, IncidentId incident);
}
