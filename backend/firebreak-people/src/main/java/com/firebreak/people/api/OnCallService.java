package com.firebreak.people.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.List;

/** On-call lookup (FR-PPL-03). Never throws because a tool is down: it answers from the cache or the owning team. */
public interface OnCallService {

    OnCallAnswer forService(ServiceId service);

    OnCallAnswer forTeam(TeamId team);

    /** Affected services first, then their related services (suggestions, FR-PPL-05). */
    List<OnCallAnswer> forIncident(IncidentId incident);
}
