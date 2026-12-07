package com.firebreak.incident.api;

import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.common.IncidentId;
import java.util.Optional;

/** Reads. Incidents the caller cannot view behave exactly like incidents that do not exist (NFR-08). */
public interface IncidentQueryService {

    /** @throws com.firebreak.common.NotFoundException when missing or not visible to the caller */
    IncidentView get(IncidentId id);

    /** Empty when the number is unknown in the caller organisation or the incident is not visible. */
    Optional<IncidentView> findByNumber(long number);

    /** Declared incidents only (triage items are in {@link TriageService}); hidden ones never count in totals. */
    Page<IncidentSummary> list(IncidentFilter filter, PageRequest page);
}
