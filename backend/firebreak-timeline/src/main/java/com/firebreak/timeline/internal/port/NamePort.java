package com.firebreak.timeline.internal.port;

import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Display names for ids, from admin and incident. Lookups never throw: where a name cannot be found the answer is a neutral
 * label, so an unavailable directory never stops an event from being recorded.
 */
public interface NamePort {

    /** One user. Anonymised users come back as "Former user #N" (B4); unknown ones as "A user". */
    String userName(OrgId org, UserId user);

    /** Batch lookup for reads. Every requested id has an entry. */
    Map<UserId, String> userNames(OrgId org, Collection<UserId> users);

    /** The name of a severity, for example "SEV2"; falls back to a name made from the rank when it cannot be read. */
    String severityName(OrgId org, UUID severityId, int rank);
}
