package com.firebreak.archfixtures.events.admin.api.events;

/** Violates K3: must not be an IncidentEvent. */
public record SeatlessParticipationRecorded(java.util.UUID eventId, com.firebreak.common.OrgId orgId, java.time.Instant occurredAt, com.firebreak.common.IncidentId incidentId, com.firebreak.common.Actor actor) implements com.firebreak.common.IncidentEvent {}
