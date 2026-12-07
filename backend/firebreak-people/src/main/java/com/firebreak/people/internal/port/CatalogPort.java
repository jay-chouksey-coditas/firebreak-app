package com.firebreak.people.internal.port;

import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.people.api.spi.OnCallRef;
import java.util.List;
import java.util.Optional;

/** Service owner and on-call reference, from catalog.api (FR-PPL-03, FR-PPL-05). */
public interface CatalogPort {

    Optional<ServiceRef> service(OrgId org, ServiceId id);

    /** Services next to the given one in the dependency graph, for paging suggestions. */
    List<ServiceId> relatedServices(OrgId org, ServiceId id);

    /** owningTeam and onCall may be null. */
    record ServiceRef(ServiceId id, String name, TeamId owningTeam, OnCallRef onCall) {
    }
}
