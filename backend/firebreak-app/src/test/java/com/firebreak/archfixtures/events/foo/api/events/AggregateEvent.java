package com.firebreak.archfixtures.events.foo.api.events;

/** Violates: carries an internal aggregate. */
public record AggregateEvent(java.util.UUID eventId, com.firebreak.common.OrgId orgId, java.time.Instant occurredAt, com.firebreak.archfixtures.events.foo.internal.FooEntity entity) implements com.firebreak.common.DomainEvent {}
