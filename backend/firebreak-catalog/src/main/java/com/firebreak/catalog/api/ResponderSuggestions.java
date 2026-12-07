package com.firebreak.catalog.api;

import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import java.util.List;
import java.util.Set;

/** Data {@code people} needs to suggest who to pull in (FR-PPL-05). Makes no external calls (NFR-04). */
public interface ResponderSuggestions {

    /** MVP range for {@code dependencyDepth} is 0..1 (2 arrives in v1). */
    int MAX_DEPTH = 1;

    /**
     * The affected services (relation AFFECTED, distance 0) plus their upstream and downstream services up to
     * {@code dependencyDepth}. Archived services are never returned as neighbours.
     *
     * @throws com.firebreak.common.ValidationException when the depth is out of range
     */
    List<ServiceContact> contactsFor(OrgId org, Set<ServiceId> affected, int dependencyDepth);
}
