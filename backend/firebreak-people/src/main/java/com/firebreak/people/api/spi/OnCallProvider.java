package com.firebreak.people.api.spi;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallTool;
import java.util.List;

/** One bean per on-call tool, implemented by integrations (D2). Every call runs under a 3 s timeout. */
public interface OnCallProvider {

    OnCallTool tool();

    boolean isConnected(OrgId org);

    /** @throws OnCallReferenceNotFoundException when the tool does not know the reference */
    List<OnCallResponder> currentOnCall(OrgId org, OnCallRef ref);

    /** Runs the escalation policy of the tool. */
    ProviderPage trigger(OrgId org, OnCallRef ref, PageMessage msg);

    void resolve(OrgId org, String providerRef);
}
