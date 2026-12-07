package com.firebreak.incident.api;

/** Lifecycle state of an incident (requirement section 4). A triage item is an incident in DETECTED. */
public enum IncidentState {
    DETECTED, DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED, RESOLVED, POST_INCIDENT_REVIEW, CLOSED, DECLINED;

    /** Active (also "open" for lists and duplicate detection): DECLARED, INVESTIGATING, IDENTIFIED, MITIGATED. */
    public boolean isActive() {
        return this == DECLARED || this == INVESTIGATING || this == IDENTIFIED || this == MITIGATED;
    }

    /** CLOSED and DECLINED are terminal. */
    public boolean isTerminal() {
        return this == CLOSED || this == DECLINED;
    }
}
