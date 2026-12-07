package com.firebreak.archfixtures.app.app.security;

import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;

/** Violates: a second RequestContext implementation. */
public class SecondContext implements RequestContext {
    public OrgId orgId() { return null; }
    public Actor actor() { return null; }
}
