package com.firebreak.timeline.internal.command;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;

/** Collects the events of one unit of work so they are published together, in order, only once its writes succeeded. */
public final class Outbox {

    private final List<Object> pending = new ArrayList<>();

    public void add(Object event) {
        pending.add(event);
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }

    public List<Object> pending() {
        return List.copyOf(pending);
    }

    void flushTo(ApplicationEventPublisher publisher) {
        pending.forEach(publisher::publishEvent);
        pending.clear();
    }
}
