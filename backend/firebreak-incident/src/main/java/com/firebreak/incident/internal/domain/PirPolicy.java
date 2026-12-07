package com.firebreak.incident.internal.domain;

/** When an incident needs a post-incident review (decisions C5 and L4). */
public final class PirPolicy {

    private PirPolicy() {}

    /** The current severity needs a PIR and the incident is not a false alarm. A triage item has no severity: false. */
    public static boolean isRequired(Boolean severityPirRequired, boolean falseAlarm) {
        return Boolean.TRUE.equals(severityPirRequired) && !falseAlarm;
    }
}
