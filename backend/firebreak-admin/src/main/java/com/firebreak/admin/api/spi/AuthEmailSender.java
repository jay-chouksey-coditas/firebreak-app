package com.firebreak.admin.api.spi;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.net.URI;

/** Implemented by integrations: emails for local login and one-time sign-in links. */
public interface AuthEmailSender {

    void sendInvite(OrgId org, UserId user, String email, URI link);

    void sendPasswordReset(OrgId org, UserId user, String email, URI link);

    /** {@code incident} is null for links not tied to an incident. */
    void sendLoginLink(OrgId org, UserId user, String email, URI link, IncidentId incident);
}
