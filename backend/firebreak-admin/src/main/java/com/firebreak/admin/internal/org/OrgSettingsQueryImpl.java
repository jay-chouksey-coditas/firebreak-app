package com.firebreak.admin.internal.org;

import com.firebreak.admin.api.OrgSettings;
import com.firebreak.admin.api.OrgSettingsQuery;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import org.springframework.stereotype.Service;

/** What other modules see. Working days are always Mon-Fri; retention is the policy actually in force. */
@Service
class OrgSettingsQueryImpl implements OrgSettingsQuery {

    private final OrgRepository orgs;

    OrgSettingsQueryImpl(OrgRepository orgs) {
        this.orgs = orgs;
    }

    @Override
    public OrgSettings settings(OrgId org) {
        Organisation o = load(org);
        return new OrgSettings(o.name(), o.timeZone(), OrgSettings.MON_FRI);
    }

    @Override
    public RetentionPolicy retention(OrgId org) {
        return load(org).effectiveRetention();
    }

    private Organisation load(OrgId org) {
        return orgs.find(org).orElseThrow(() -> new NotFoundException("Organisation not found"));
    }
}
