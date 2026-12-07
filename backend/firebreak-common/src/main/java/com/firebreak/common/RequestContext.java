package com.firebreak.common;

/** Read-only view of the current tenant and actor. Implemented only in firebreak-app. */
public interface RequestContext {

    OrgId orgId();

    Actor actor();
}
