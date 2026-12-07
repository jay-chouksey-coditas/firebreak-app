package com.firebreak.incident.internal.domain;

import static com.firebreak.incident.api.IncidentState.DECLARED;
import static com.firebreak.incident.api.IncidentState.IDENTIFIED;
import static com.firebreak.incident.api.IncidentState.INVESTIGATING;
import static com.firebreak.incident.api.IncidentState.MITIGATED;
import static com.firebreak.incident.api.IncidentState.POST_INCIDENT_REVIEW;
import static com.firebreak.incident.api.IncidentState.RESOLVED;

import com.firebreak.incident.api.IncidentState;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The state pairs reachable through the REST transition endpoint (specs 3.6): 20 of the 81 pairs. Entering
 * POST_INCIDENT_REVIEW and CLOSED is done by pir through startReview and close, never through this table.
 */
public final class TransitionRules {

    private static final Map<IncidentState, Set<IncidentState>> ALLOWED = new EnumMap<>(IncidentState.class);
    private static final Map<IncidentState, Set<IncidentState>> REOPEN = new EnumMap<>(IncidentState.class);

    static {
        for (IncidentState from : IncidentState.values()) {
            ALLOWED.put(from, EnumSet.noneOf(IncidentState.class));
            REOPEN.put(from, EnumSet.noneOf(IncidentState.class));
        }
        Set<IncidentState> active = EnumSet.of(DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED);
        for (IncidentState from : active) {
            for (IncidentState to : active) {
                if (from != to) {
                    ALLOWED.get(from).add(to);
                }
            }
            ALLOWED.get(from).add(RESOLVED);
        }
        for (IncidentState to : EnumSet.of(INVESTIGATING, IDENTIFIED, MITIGATED)) {
            ALLOWED.get(RESOLVED).add(to);
            REOPEN.get(RESOLVED).add(to);
        }
        ALLOWED.get(POST_INCIDENT_REVIEW).add(INVESTIGATING);
        REOPEN.get(POST_INCIDENT_REVIEW).add(INVESTIGATING);
    }

    private TransitionRules() {}

    public static boolean isAllowed(IncidentState from, IncidentState to) {
        return ALLOWED.get(from).contains(to);
    }

    /** A move out of RESOLVED or POST_INCIDENT_REVIEW back to an active state. */
    public static boolean isReopen(IncidentState from, IncidentState to) {
        return REOPEN.get(from).contains(to);
    }
}
