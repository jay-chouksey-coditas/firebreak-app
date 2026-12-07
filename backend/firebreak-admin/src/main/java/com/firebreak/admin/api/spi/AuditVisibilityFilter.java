package com.firebreak.admin.api.spi;

import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;

/**
 * Implemented by incident: hides audit entries about restricted incidents from admins who are not members (NFR-08).
 * When absent, Admins see everything.
 */
public interface AuditVisibilityFilter {

    boolean visible(OrgId org, UserId viewer, AuditEntryRef entry);
}
