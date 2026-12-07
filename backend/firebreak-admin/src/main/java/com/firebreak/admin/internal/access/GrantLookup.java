package com.firebreak.admin.internal.access;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;

/** Whether a person holds an open paged-participation grant for an incident. Implemented with the grants (ADM-T13). */
public interface GrantLookup {

    boolean hasOpenGrant(OrgId org, UserId user, IncidentId incident);
}
