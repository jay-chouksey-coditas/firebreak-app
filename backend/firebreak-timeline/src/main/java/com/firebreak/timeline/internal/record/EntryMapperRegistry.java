package com.firebreak.timeline.internal.record;

import com.firebreak.common.IncidentEvent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The mappers by concrete event class, resolved once at start-up. Two mappers for one class is a wiring error. A class can
 * also be marked as handled elsewhere ({@link #suppress}): it then makes no entry and no unmapped-event count, which is how
 * evidence redaction avoids a stray OTHER entry holding the redacted values.
 */
@Component
public class EntryMapperRegistry {

    private final Map<Class<?>, EntryMapper<?>> mappers = new ConcurrentHashMap<>();
    private final Set<Class<?>> suppressed = ConcurrentHashMap.newKeySet();

    public EntryMapperRegistry(List<EntryMapper<?>> all) {
        for (EntryMapper<?> m : all) {
            register(m);
        }
    }

    public void register(EntryMapper<?> mapper) {
        EntryMapper<?> previous = mappers.putIfAbsent(mapper.eventType(), mapper);
        if (previous != null) {
            throw new IllegalStateException("Two timeline mappers for " + mapper.eventType().getName());
        }
    }

    @SuppressWarnings("unchecked")
    public <E extends IncidentEvent> Optional<EntryMapper<E>> find(Class<E> type) {
        return Optional.ofNullable((EntryMapper<E>) mappers.get(type));
    }

    /** Marks an event class as handled by another listener of this module. */
    public void suppress(Class<?> eventClass) {
        suppressed.add(eventClass);
    }

    public boolean isSuppressed(Class<?> eventClass) {
        return suppressed.contains(eventClass);
    }

    public Set<Class<?>> mappedClasses() {
        return Set.copyOf(mappers.keySet());
    }
}
