package com.firebreak.people.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import java.util.List;

/** Who takes part in an incident (FR-PPL-06). Joining and leaving are idempotent. */
public interface ParticipantService {

    List<ParticipantView> list(IncidentId incident);

    /** The original join source is kept when the user already takes part. */
    ParticipantView join(IncidentId incident, UserId user, JoinSource source);

    void leave(IncidentId incident, UserId user);

    boolean isActiveParticipant(IncidentId incident, UserId user);
}
