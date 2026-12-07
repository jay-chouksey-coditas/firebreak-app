package com.firebreak.common;

import java.time.Instant;
import java.util.UUID;

/**
 * An event published by one module that other modules can react to.
 * Modules talk to each other through these events instead of calling into each other.
 */
public interface DomainEvent {

    /** Unique per event; consumers use it to de-duplicate. */
    UUID eventId();

    /** The tenant this event belongs to. */
    OrgId orgId();

    /** When the event happened. */
    Instant occurredAt();
}
