package com.firebreak.app.stream;

import com.firebreak.common.OrgId;
import java.util.Objects;
import java.util.UUID;

/**
 * What travels between nodes and to browsers: ids and a reference, never the event itself (it stays small enough for a
 * PostgreSQL NOTIFY, and a client that wants the content fetches it through the REST API, where access is checked
 * again).
 *
 * @param eventId    the domain event id; clients and nodes de-duplicate on it
 * @param topic      where it is published
 * @param orgId      the tenant; a message never reaches another tenant
 * @param eventType  simple name of the event type, for example {@code ParticipantJoined}
 * @param incidentId the incident the event is about, if any. On an {@code org:} topic it decides whether the message
 *                   may be shown to someone who cannot view that incident (FR-DEC-07)
 * @param payloadRef optional REST path of the changed resource; null if there is none
 */
public record PushMessage(UUID eventId, Topic topic, OrgId orgId, String eventType, UUID incidentId, String payloadRef) {

    public PushMessage {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(orgId, "orgId");
        Objects.requireNonNull(eventType, "eventType");
    }
}
