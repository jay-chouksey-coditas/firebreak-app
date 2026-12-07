package com.firebreak.people.internal.role;

import java.util.List;

/** The four roles every organisation has (FR-PPL-01). Seeded on first access, never archived. */
public final class BuiltInRoles {

    public static final String IC = "IC";
    public static final String COMMS_LEAD = "COMMS_LEAD";
    public static final String SCRIBE = "SCRIBE";
    public static final String TECH_LEAD = "TECH_LEAD";

    public record Def(String key, String name, String description, int sortOrder) {
    }

    public static final List<Def> ALL = List.of(
            new Def(IC, "Incident Commander", "Owns the incident: sets priorities, decides, and makes sure someone is driving every thread.", 1),
            new Def(COMMS_LEAD, "Communications Lead", "Keeps stakeholders, customers and the status page informed so responders can stay focused.", 2),
            new Def(SCRIBE, "Scribe", "Records what happens and what is decided, so the timeline and the review are accurate.", 3),
            new Def(TECH_LEAD, "Technical Lead", "Leads the technical investigation and proposes the fix or mitigation.", 4));

    private BuiltInRoles() {}
}
