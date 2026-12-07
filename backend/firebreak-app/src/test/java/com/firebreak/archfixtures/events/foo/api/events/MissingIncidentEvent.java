package com.firebreak.archfixtures.events.foo.api.events;

/** Violates: carries an IncidentId but is only a DomainEvent. */
public record MissingIncidentEvent(java.util.UUID eventId, com.firebreak.common.OrgId orgId, java.time.Instant occurredAt, com.firebreak.common.IncidentId incidentId) implements com.firebreak.common.DomainEvent {}
