package com.firebreak.admin.support;

import com.firebreak.admin.api.spi.AuditEntryRef;
import com.firebreak.admin.api.spi.AuditVisibilityFilter;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.HashSet;
import java.util.Set;

/** Hides audit entries about the listed (restricted) incidents from every viewer. */
public class FakeAuditVisibilityFilter implements AuditVisibilityFilter {

    public final Set<IncidentId> hiddenIncidents = new HashSet<>();

    @Override
    public boolean visible(OrgId org, UserId viewer, AuditEntryRef entry) {
        return entry.incidentId() == null || !hiddenIncidents.contains(entry.incidentId());
    }
}
