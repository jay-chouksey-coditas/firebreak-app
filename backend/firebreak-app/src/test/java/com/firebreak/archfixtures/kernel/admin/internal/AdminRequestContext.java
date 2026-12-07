package com.firebreak.archfixtures.kernel.admin.internal;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;

/** Violates: RequestContext implemented outside app. */
public class AdminRequestContext implements RequestContext {
    public OrgId orgId() { return null; }
    public Actor actor() { return null; }
}
