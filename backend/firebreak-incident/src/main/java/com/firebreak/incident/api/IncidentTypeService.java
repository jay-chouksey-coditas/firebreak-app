package com.firebreak.incident.api;

import java.util.List;
import java.util.Optional;

/** Incident types of the caller organisation. Reads: any org user. Writes: Admin only. */
public interface IncidentTypeService {

    List<IncidentTypeView> list(boolean includeArchived);

    Optional<IncidentTypeView> find(IncidentTypeId id);

    IncidentTypeView create(SaveIncidentType command);

    IncidentTypeView update(IncidentTypeId id, SaveIncidentType command);

    IncidentTypeView archive(IncidentTypeId id);
}
