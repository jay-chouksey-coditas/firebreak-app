package com.firebreak.catalog.internal.service;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Collects the events of one unit of work so they are published together, in order, only once every database write
 * of it has succeeded (a failure part-way publishes nothing).
 */
public final class Outbox {

    private final List<Object> pending = new ArrayList<>();

    public void add(Object event) {
        pending.add(event);
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }

    public void flushTo(ApplicationEventPublisher publisher) {
        pending.forEach(publisher::publishEvent);
        pending.clear();
    }
}
