package com.firebreak.admin.api;

import com.firebreak.common.OrgId;

/** Read access to organisation settings and retention. */
public interface OrgSettingsQuery {

    OrgSettings settings(OrgId org);

    RetentionPolicy retention(OrgId org);
}
