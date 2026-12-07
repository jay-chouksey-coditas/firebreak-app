package com.firebreak.incident.api;

import com.firebreak.common.IncidentId;
import java.util.List;

/** Alerts linked to an incident, for the context panel (FR-CTX-03). */
public interface AlertQueryService {

    /** @throws com.firebreak.common.NotFoundException when the incident is missing or not visible to the caller */
    List<AlertView> alertsFor(IncidentId incident);
}
