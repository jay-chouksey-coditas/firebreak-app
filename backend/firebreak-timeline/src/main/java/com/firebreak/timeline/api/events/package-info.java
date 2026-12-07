/**
 * Domain events published by the Timeline module (specs 5). All are IncidentEvents that report
 * {@code timelineVisible() == false} (decision G2) and are pushed to connected clients (NFR-03).
 */
@NamedInterface("events")
package com.firebreak.timeline.api.events;

import org.springframework.modulith.NamedInterface;
