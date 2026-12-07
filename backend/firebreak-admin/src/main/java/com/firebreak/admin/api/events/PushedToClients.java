package com.firebreak.admin.api.events;

import com.firebreak.common.DomainEvent;

/** Marker: the app relays events of this type to connected clients (specs 3.6, 5). */
public interface PushedToClients extends DomainEvent {
}
