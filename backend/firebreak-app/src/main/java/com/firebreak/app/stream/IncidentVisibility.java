package com.firebreak.app.stream;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;

/**
 * Whether a caller may see an incident (restricted incidents are visible to their members only, FR-DEC-07). This is the
 * stream's view of {@code incident.api.IncidentAccess.canView(IncidentId, UserId)}; the incident module has not shipped
 * that API yet, so until an adapter bean exists the default denies every incident, which is the safe side (see
 * {@link DenyAllIncidentVisibility}). How an API-key caller (an {@code IntegrationActor}, not a user) maps onto
 * {@code canView} is open (app tasks, ambiguity B) and is the adapter's decision, which is why the actor is passed whole.
 *
 * <p>Called once per message per connection; implementations are expected to cache.
 */
public interface IncidentVisibility {

    boolean canView(OrgId org, Actor actor, IncidentId incident);
}
