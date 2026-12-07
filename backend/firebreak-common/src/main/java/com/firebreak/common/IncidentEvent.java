package com.firebreak.common;

/** A {@link DomainEvent} about one specific incident; recorded by the timeline module. */
public interface IncidentEvent extends DomainEvent {

    IncidentId incidentId();

    Actor actor();

    /** Override to return false for incident-scoped events that must not appear on the timeline. */
    default boolean timelineVisible() {
        return true;
    }
}
