package com.firebreak.people.testsupport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;

/** Collects every published event in order. */
public class RecordingEvents implements ApplicationEventPublisher {

    private final List<Object> all = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void publishEvent(Object event) {
        all.add(event);
    }

    public List<Object> all() {
        synchronized (all) {
            return new ArrayList<>(all);
        }
    }

    public <E> List<E> of(Class<E> type) {
        synchronized (all) {
            return all.stream().filter(type::isInstance).map(type::cast).toList();
        }
    }

    public void clear() {
        all.clear();
    }
}
