package com.firebreak.timeline.api;

import java.time.Instant;

/**
 * The editable fields of an entry (invariant T3): title and body for every origin, occurredAt for manual entries only.
 * A field that is {@link Change#unchanged()} is left alone; the body may be cleared with {@code Change.to(null)}.
 */
public record EditEntry(Change<String> title, Change<String> body, Change<Instant> occurredAt) {

    public EditEntry {
        title = title == null ? Change.unchanged() : title;
        body = body == null ? Change.unchanged() : body;
        occurredAt = occurredAt == null ? Change.unchanged() : occurredAt;
    }

    public static EditEntry title(String title) {
        return new EditEntry(Change.to(title), null, null);
    }

    public static EditEntry body(String body) {
        return new EditEntry(null, Change.to(body), null);
    }

    public static EditEntry occurredAt(Instant occurredAt) {
        return new EditEntry(null, null, Change.to(occurredAt));
    }

    public EditEntry withTitle(String newTitle) {
        return new EditEntry(Change.to(newTitle), body, occurredAt);
    }

    public EditEntry withBody(String newBody) {
        return new EditEntry(title, Change.to(newBody), occurredAt);
    }

    public EditEntry withOccurredAt(Instant newOccurredAt) {
        return new EditEntry(title, body, Change.to(newOccurredAt));
    }
}
