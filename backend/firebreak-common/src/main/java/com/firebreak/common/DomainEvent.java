package com.firebreak.common;

import java.time.Instant;

/**
 * An event published by one module that other modules can react to.
 * Modules talk to each other through these events instead of calling into each other.
 */
public interface DomainEvent {

    /** When the event happened. */
    Instant occurredAt();
}
