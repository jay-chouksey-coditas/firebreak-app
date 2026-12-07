/**
 * Domain events published by the Admin module. None is an {@code IncidentEvent}: even
 * {@code SeatlessParticipationRecorded}, which carries an incident id, is a billing fact (decision K3).
 */
@NamedInterface("events")
package com.firebreak.admin.api.events;

import org.springframework.modulith.NamedInterface;
