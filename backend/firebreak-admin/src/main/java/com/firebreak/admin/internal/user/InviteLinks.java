package com.firebreak.admin.internal.user;

import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.net.URI;

/** Builds the link in an invite email. The token-based implementation arrives with local login (ADM-T10). */
public interface InviteLinks {

    URI forInvite(OrgId org, UserId user);
}
