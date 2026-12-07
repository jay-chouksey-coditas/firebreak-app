package com.firebreak.admin.api.spi;

import com.firebreak.common.OrgId;

/** Implemented by integrations: emails and pushes notices to admins. */
public interface AdminNotifier {

    void notifyAdmins(OrgId org, AdminNotice notice);
}
