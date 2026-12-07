package com.firebreak.admin.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.context.event.EventListener;

/** Remembers every Firebreak event published in the test context, so tests can assert on events and audit events. */
public class CapturedEvents {

    private final List<Object> events = Collections.synchronizedList(new ArrayList<>());

    @EventListener
    public void on(Object event) {
        if (event.getClass().getName().startsWith("com.firebreak.")) {
            events.add(event);
        }
    }

    public void clear() {
        events.clear();
    }

    public <T> List<T> of(Class<T> type) {
        synchronized (events) {
            return events.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }
}
