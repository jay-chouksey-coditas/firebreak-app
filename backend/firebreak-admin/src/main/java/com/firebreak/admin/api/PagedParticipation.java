package com.firebreak.admin.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Instant;

/** Called by people when someone without a paid seat is paged into an incident (FR-ADM-06). */
public interface PagedParticipation {

    /** Idempotent. Returns NOT_NEEDED if the user already has a paid seat. No seat or plan check is ever made. */
    GrantResult grantPagedParticipation(OrgId org, UserId user, IncidentId incident, Instant pagedAt);

    void endPagedParticipation(OrgId org, UserId user, IncidentId incident);

    /**
     * Returns the existing user for that email, or creates a provisional VIEWER (source PAGED_PROVISIONAL) and sends
     * a one-time sign-in link for the incident (decision A7). Idempotent per (org, email).
     */
    UserId provisionPagedUser(OrgId org, String email, String displayName, IncidentId incident);
}
