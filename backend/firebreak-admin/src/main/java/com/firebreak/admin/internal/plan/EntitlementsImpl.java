package com.firebreak.admin.internal.plan;

import com.firebreak.admin.api.Entitlements;
import com.firebreak.admin.api.Feature;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.OrgId;
import org.springframework.stereotype.Service;

@Service
public class EntitlementsImpl implements Entitlements {

    public static final String PLAN_REQUIRED = "PLAN_REQUIRED";

    private final OrgService orgs;
    private final EntitlementCache cache;

    EntitlementsImpl(OrgService orgs, EntitlementCache cache) {
        this.orgs = orgs;
        this.cache = cache;
    }

    @Override
    public Plan planOf(OrgId org) {
        return cache.plan(org, () -> orgs.get(org).plan());
    }

    @Override
    public boolean has(OrgId org, Feature feature) {
        return EntitlementTable.has(planOf(org), feature);
    }

    @Override
    public void require(OrgId org, Feature feature) {
        if (!has(org, feature)) {
            throw ForbiddenException.withCode(PLAN_REQUIRED, "This feature needs the Paid plan");
        }
    }

    @Override
    public int maxStatusPages(OrgId org) {
        return EntitlementTable.maxStatusPages(planOf(org));
    }
}
