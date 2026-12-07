package com.firebreak.archfixtures.app.app.security;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;

/** One of two RequestContext implementations inside app (the other is SecondContext). */
public class FirstContext implements RequestContext {
    public OrgId orgId() { return null; }
    public Actor actor() { return null; }
}
