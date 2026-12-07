package com.firebreak.timeline.internal.record;

import com.firebreak.common.IncidentEvent;

/**
 * Turns one kind of upstream event into the content of a timeline entry. A mapper is a small bean: the recorder supplies
 * the envelope (organisation, incident, actor, occurredAt, source event, dedupe key), the mapper only the content.
 * Mappers make no remote calls except display-name lookups; key timestamps are handled by a LifecycleHook.
 */
public interface EntryMapper<E extends IncidentEvent> {

    Class<E> eventType();

    MappedEntry map(E event);
}
