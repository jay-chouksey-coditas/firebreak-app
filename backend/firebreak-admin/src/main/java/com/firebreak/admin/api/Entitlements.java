package com.firebreak.admin.api;

import com.firebreak.common.ForbiddenException;
import com.firebreak.common.OrgId;

/** What the organisation's plan includes. */
public interface Entitlements {

    Plan planOf(OrgId org);

    boolean has(OrgId org, Feature feature);

    /** @throws ForbiddenException with code PLAN_REQUIRED when the plan lacks the feature */
    void require(OrgId org, Feature feature);

    int maxStatusPages(OrgId org);
}
