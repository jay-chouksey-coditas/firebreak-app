/**
 * Domain events published by the Incident module (specs 5). Incident-scoped events implement IncidentEvent; the
 * ones marked as pushed also implement PushedToClients so the app relays them to connected clients (NFR-03).
 */
@NamedInterface("events")
package com.firebreak.incident.api.events;

import org.springframework.modulith.NamedInterface;
