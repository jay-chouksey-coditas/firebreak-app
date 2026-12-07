package com.firebreak.archfixtures.events.foo.internal;

/** Violates: an event record outside api.events. */
public record MisplacedEvent(java.util.UUID eventId, com.firebreak.common.OrgId orgId, java.time.Instant occurredAt) implements com.firebreak.common.DomainEvent {}
