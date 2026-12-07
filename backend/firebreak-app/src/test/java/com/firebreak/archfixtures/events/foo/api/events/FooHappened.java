package com.firebreak.archfixtures.events.foo.api.events;

/** Violates: an event that is not a record. */
public class FooHappened implements com.firebreak.common.DomainEvent {
    public java.util.UUID eventId() { return null; }
    public com.firebreak.common.OrgId orgId() { return null; }
    public java.time.Instant occurredAt() { return null; }
}
