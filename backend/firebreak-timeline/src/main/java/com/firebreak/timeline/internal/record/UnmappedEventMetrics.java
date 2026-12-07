package com.firebreak.timeline.internal.record;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Makes a missing mapper noticeable (specs 6.2 step 3): the counter {@code timeline.unmapped_events{eventType}} counts every
 * recorded unmapped event, and one WARN per event class per start names the class.
 */
@Component
public class UnmappedEventMetrics {

    public static final String COUNTER = "timeline.unmapped_events";

    private static final Logger LOG = LoggerFactory.getLogger(UnmappedEventMetrics.class);

    private final MeterRegistry registry;
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    public UnmappedEventMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void unmapped(Class<?> eventClass) {
        registry.counter(COUNTER, "eventType", eventClass.getSimpleName()).increment();
        if (warned.add(eventClass.getName())) {
            LOG.warn("Timeline has no mapper for {}; recording it as an OTHER entry. Add an EntryMapper for it.", eventClass.getName());
        }
    }
}
