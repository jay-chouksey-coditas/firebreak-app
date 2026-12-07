package com.firebreak.incident.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;

/** Collects published events so tests can assert on them. */
public final class RecordingPublisher implements ApplicationEventPublisher {

    private final List<Object> events = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void publishEvent(Object event) {
        events.add(event);
    }

    public List<Object> all() {
        synchronized (events) {
            return List.copyOf(events);
        }
    }

    public <T> List<T> of(Class<T> type) {
        return all().stream().filter(type::isInstance).map(type::cast).toList();
    }

    public void clear() {
        events.clear();
    }
}
