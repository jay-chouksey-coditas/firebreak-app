package com.firebreak.archfixtures.events.foo.api.events;

/** Violates: overrides timelineVisible() without being on the hidden list. */
public record FooOverrides(java.util.UUID eventId, com.firebreak.common.OrgId orgId, java.time.Instant occurredAt, com.firebreak.common.IncidentId incidentId, com.firebreak.common.Actor actor) implements com.firebreak.common.IncidentEvent {
    @Override public boolean timelineVisible() { return true; }
}
