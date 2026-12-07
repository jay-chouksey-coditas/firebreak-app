package com.firebreak.timeline.internal.domain;

import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.timeline.api.AnnotationId;
import com.firebreak.timeline.api.EditEntry;
import com.firebreak.timeline.api.Origin;
import com.firebreak.timeline.api.TimelineEntryId;
import com.firebreak.timeline.api.TimelineEntryType;
import com.firebreak.timeline.api.TimelineEntryView;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One entry of the incident timeline (specs 3.1). The invariants live here:
 * <ul>
 *   <li>T2: recordedAt, sequence, origin, type, actor, sourceEvent and payload never change after insert. The one exception
 *       is {@link #redact}, evidence redaction (NFR-08).
 *   <li>T3: only title and body (all origins) and occurredAt (manual entries only) can be edited.
 *   <li>T5: automatic entries cannot be retracted.
 *   <li>T6: a manual occurredAt may lie at most one minute in the future.
 *   <li>T8: a manual entry is always a NOTE.
 * </ul>
 * Version 1 is the first stored state; every change that is visible to a client adds one. Annotations do not.
 */
public final class TimelineEntry {

    /** Everything a stored entry consists of, for the persistence layer. */
    public record Snapshot(TimelineEntryId id, OrgId orgId, IncidentId incidentId, long sequence, TimelineEntryType type, Origin origin,
            Instant occurredAt, Instant recordedAt, Actor actor, String title, String body, Map<String, Object> payload,
            String sourceEvent, String dedupeKey, boolean backdated, boolean retracted, Actor retractedBy, Instant retractedAt,
            String retractReason, Instant editedAt, Actor editedBy, long version, Instant changedAt, List<Annotation> annotations) {
    }

    private final TimelineEntryId id;
    private final OrgId orgId;
    private final IncidentId incidentId;
    private long sequence;
    private final TimelineEntryType type;
    private final Origin origin;
    private Instant occurredAt;
    private final Instant recordedAt;
    private final Actor actor;
    private String title;
    private String body;
    private Map<String, Object> payload;
    private final String sourceEvent;
    private final String dedupeKey;
    private boolean backdated;
    private boolean retracted;
    private Actor retractedBy;
    private Instant retractedAt;
    private String retractReason;
    private Instant editedAt;
    private Actor editedBy;
    private long version;
    private Instant changedAt;
    private final List<Annotation> annotations;

    private TimelineEntry(Snapshot s) {
        this.id = s.id();
        this.orgId = s.orgId();
        this.incidentId = s.incidentId();
        this.sequence = s.sequence();
        this.type = s.type();
        this.origin = s.origin();
        this.occurredAt = s.occurredAt();
        this.recordedAt = s.recordedAt();
        this.actor = s.actor();
        this.title = s.title();
        this.body = s.body();
        this.payload = s.payload() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(s.payload());
        this.sourceEvent = s.sourceEvent();
        this.dedupeKey = s.dedupeKey();
        this.backdated = s.backdated();
        this.retracted = s.retracted();
        this.retractedBy = s.retractedBy();
        this.retractedAt = s.retractedAt();
        this.retractReason = s.retractReason();
        this.editedAt = s.editedAt();
        this.editedBy = s.editedBy();
        this.version = s.version();
        this.changedAt = s.changedAt();
        this.annotations = s.annotations() == null ? new ArrayList<>() : new ArrayList<>(s.annotations());
    }

    public static TimelineEntry restore(Snapshot s) {
        return new TimelineEntry(s);
    }

    // ---- creation ----

    /**
     * A hand-written entry: always a NOTE (T8). occurredAt defaults to now; it may be back-dated without limit but not more
     * than a minute ahead (T6). Title and body are validated, not cut, so the user hears about a mistake.
     */
    public static TimelineEntry manual(OrgId org, IncidentId incident, Actor actor, String title, String body, Instant occurredAt, Clock clock) {
        Instant now = clock.instant();
        Instant at = occurredAt == null ? now : occurredAt;
        List<String> errors = new ArrayList<>();
        String t = requireTitle(title, errors);
        String b = checkBody(body, errors);
        checkNotFuture(at, now, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        boolean backdated = isBackdated(Origin.MANUAL, at, now);
        return new TimelineEntry(new Snapshot(TimelineEntryId.random(), org, incident, 0, TimelineEntryType.NOTE, Origin.MANUAL, at, now,
                actor, t, b, new LinkedHashMap<>(), null, null, backdated, false, null, null, null, null, null, 1, now, List.of()));
    }

    /**
     * An entry made from another module's event. occurredAt is the event's own time, so a late arrival is not back-dated
     * (that flag is for manual entries). Text over the limits is cut, never rejected.
     */
    public static TimelineEntry automatic(OrgId org, IncidentId incident, Actor actor, TimelineEntryType type, String title, String body,
            Map<String, Object> payload, Instant occurredAt, String sourceEvent, String dedupeKey, Clock clock) {
        Instant now = clock.instant();
        return new TimelineEntry(new Snapshot(TimelineEntryId.random(), org, incident, 0, type, Origin.AUTOMATIC, occurredAt, now, actor,
                Truncator.title(title), Truncator.body(body), payload, sourceEvent, dedupeKey, false, false, null, null, null, null, null,
                1, now, List.of()));
    }

    /** A pinned chat message: occurredAt is when it was posted, whatever that was (T6 is for manual entries). */
    public static TimelineEntry pinned(OrgId org, IncidentId incident, Actor pinnedBy, String title, String body, Map<String, Object> payload,
            Instant postedAt, String dedupeKey, Clock clock) {
        Instant now = clock.instant();
        return new TimelineEntry(new Snapshot(TimelineEntryId.random(), org, incident, 0, TimelineEntryType.PINNED_MESSAGE, Origin.PINNED,
                postedAt, now, pinnedBy, Truncator.title(title), Truncator.body(body), payload, null, dedupeKey, false, false, null, null,
                null, null, null, 1, now, List.of()));
    }

    // ---- behaviour ----

    /**
     * Applies the editable fields that differ from the stored ones and returns their names (title, body, occurredAt) in that
     * order. An edit that changes nothing returns an empty list and leaves the entry untouched (no version bump).
     *
     * @throws ConflictException   the entry is retracted
     * @throws ValidationException a field is invalid, or occurredAt is edited on an automatic or pinned entry (T3), or is in
     *                             the future (T6)
     */
    public List<String> edit(EditEntry cmd, Actor editor, Clock clock) {
        if (retracted) {
            throw ConflictException.withCode("ENTRY_RETRACTED", "A retracted entry cannot be changed");
        }
        Instant now = clock.instant();
        List<String> errors = new ArrayList<>();
        String newTitle = title;
        if (cmd.title().present()) {
            newTitle = requireTitle(cmd.title().value(), errors);
        }
        String newBody = body;
        if (cmd.body().present()) {
            newBody = checkBody(cmd.body().value(), errors);
        }
        Instant newOccurredAt = occurredAt;
        if (cmd.occurredAt().present()) {
            if (origin != Origin.MANUAL) {
                errors.add("occurredAt: only manual entries can be moved; " + origin.name().toLowerCase() + " entries mirror their source");
            } else if (cmd.occurredAt().value() == null) {
                errors.add("occurredAt: must not be empty");
            } else {
                newOccurredAt = cmd.occurredAt().value();
                checkNotFuture(newOccurredAt, now, errors);
            }
        }
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(newTitle, title)) {
            changed.add("title");
        }
        if (!Objects.equals(newBody, body)) {
            changed.add("body");
        }
        if (!newOccurredAt.equals(occurredAt)) {
            changed.add("occurredAt");
        }
        if (changed.isEmpty()) {
            return changed;
        }
        title = newTitle;
        body = newBody;
        occurredAt = newOccurredAt;
        backdated = isBackdated(origin, occurredAt, recordedAt);
        touch(now);
        editedAt = now;
        editedBy = editor;
        return changed;
    }

    /**
     * Soft removal of a manual or pinned entry (T5). Returns false, changing nothing, when it is already retracted.
     *
     * @throws ConflictException for an automatic entry
     * @throws ValidationException when the reason is blank or too long
     */
    public boolean retract(Actor by, String reason, Clock clock) {
        if (origin == Origin.AUTOMATIC) {
            throw ConflictException.withCode("ENTRY_NOT_RETRACTABLE", "Automatic entries record facts of other modules and cannot be retracted");
        }
        String r = Truncator.clean(reason);
        if (r == null || r.isBlank()) {
            throw invalid(List.of("reason: must not be blank"));
        }
        if (Truncator.length(r) > EntryLimits.REASON_MAX) {
            throw invalid(List.of("reason: must be at most " + EntryLimits.REASON_MAX + " characters"));
        }
        if (retracted) {
            return false;
        }
        Instant now = clock.instant();
        retracted = true;
        retractedBy = by;
        retractedAt = now;
        retractReason = r;
        touch(now);
        return true;
    }

    /** A pinned message was pinned again after being retracted: the same entry comes back. False when it was not retracted. */
    public boolean unretract(Actor by, Clock clock) {
        if (!retracted) {
            return false;
        }
        Instant now = clock.instant();
        retracted = false;
        retractedBy = null;
        retractedAt = null;
        retractReason = null;
        touch(now);
        editedAt = now;
        editedBy = by;
        return true;
    }

    /**
     * Evidence redaction (NFR-08, the one exception to T2): label, url and title become "Redacted evidence" and the payload is
     * marked redacted. Returns false when it already is. Works on a retracted entry too: privacy wins.
     */
    public boolean redact(Actor by, Clock clock) {
        if (type != TimelineEntryType.EVIDENCE || Boolean.TRUE.equals(payload.get("redacted"))) {
            return false;
        }
        Instant now = clock.instant();
        if (payload.containsKey("label")) {
            payload.put("label", EntryLimits.REDACTED);
        }
        if (payload.containsKey("url")) {
            payload.put("url", EntryLimits.REDACTED);
        }
        payload.put("redacted", true);
        title = EntryLimits.REDACTED;
        touch(now);
        editedAt = now;
        editedBy = by;
        return true;
    }

    /** Applied to a new EVIDENCE entry whose redaction arrived first (the tombstone case); no version change, it is new. */
    public void scrubEvidenceOnCreate() {
        if (type != TimelineEntryType.EVIDENCE) {
            return;
        }
        if (payload.containsKey("label")) {
            payload.put("label", EntryLimits.REDACTED);
        }
        if (payload.containsKey("url")) {
            payload.put("url", EntryLimits.REDACTED);
        }
        payload.put("redacted", true);
        title = EntryLimits.REDACTED;
    }

    /** @throws ConflictException when the entry is retracted; @throws ValidationException for empty or over-long text */
    public Annotation annotate(UserId author, String text, Clock clock) {
        if (retracted) {
            throw ConflictException.withCode("ENTRY_RETRACTED", "A retracted entry cannot be annotated");
        }
        String t = requireAnnotationText(text);
        Instant now = clock.instant();
        Annotation a = new Annotation(AnnotationId.random(), author, t, now, null);
        annotations.add(a);
        changedAt = now;
        return a;
    }

    /**
     * @throws NotFoundException  the annotation is not on this entry
     * @throws ForbiddenException the editor is not the author (not even an Admin)
     */
    public Annotation editAnnotation(AnnotationId annotation, UserId editor, String text, Clock clock) {
        Annotation a = annotations.stream().filter(x -> x.id().equals(annotation)).findFirst()
                .orElseThrow(() -> new NotFoundException("Annotation not found"));
        if (retracted) {
            throw ConflictException.withCode("ENTRY_RETRACTED", "A retracted entry cannot be annotated");
        }
        if (!a.author().equals(editor)) {
            throw new ForbiddenException("Only the author can edit an annotation");
        }
        String t = requireAnnotationText(text);
        Instant now = clock.instant();
        a.edit(t, now);
        changedAt = now;
        return a;
    }

    /** Set by the repository when it assigns the next per-incident sequence. */
    public void assignSequence(long next) {
        if (sequence != 0) {
            throw new IllegalStateException("sequence is assigned once");
        }
        this.sequence = next;
    }

    private void touch(Instant now) {
        version++;
        changedAt = now;
    }

    // ---- validation ----

    private static String requireTitle(String title, List<String> errors) {
        String t = Truncator.clean(title);
        if (t == null || t.isBlank()) {
            errors.add("title: must not be blank");
            return null;
        }
        if (Truncator.length(t) > EntryLimits.TITLE_MAX) {
            errors.add("title: must be at most " + EntryLimits.TITLE_MAX + " characters");
        }
        return t;
    }

    private static String checkBody(String body, List<String> errors) {
        String b = Truncator.clean(body);
        if (b != null && b.isEmpty()) {
            return null;
        }
        if (b != null && Truncator.length(b) > EntryLimits.BODY_MAX) {
            errors.add("body: must be at most " + EntryLimits.BODY_MAX + " characters");
        }
        return b;
    }

    private static String requireAnnotationText(String text) {
        String t = Truncator.clean(text);
        if (t == null || t.isBlank()) {
            throw invalid(List.of("text: must not be blank"));
        }
        if (Truncator.length(t) > EntryLimits.ANNOTATION_MAX) {
            throw invalid(List.of("text: must be at most " + EntryLimits.ANNOTATION_MAX + " characters"));
        }
        return t;
    }

    private static void checkNotFuture(Instant at, Instant now, List<String> errors) {
        if (at.isAfter(now.plus(EntryLimits.FUTURE_TOLERANCE))) {
            errors.add("occurredAt: must not be more than one minute in the future");
        }
    }

    static boolean isBackdated(Origin origin, Instant occurredAt, Instant recordedAt) {
        return origin == Origin.MANUAL && occurredAt.isBefore(recordedAt.minus(EntryLimits.BACKDATED_AFTER));
    }

    private static ValidationException invalid(List<String> errors) {
        return new ValidationException("Request is invalid", errors);
    }

    // ---- reads ----

    public TimelineEntryId id() {
        return id;
    }

    public OrgId orgId() {
        return orgId;
    }

    public IncidentId incidentId() {
        return incidentId;
    }

    public long sequence() {
        return sequence;
    }

    public TimelineEntryType type() {
        return type;
    }

    public Origin origin() {
        return origin;
    }

    public Instant occurredAt() {
        return occurredAt;
    }

    public Instant recordedAt() {
        return recordedAt;
    }

    public Actor actor() {
        return actor;
    }

    public String title() {
        return title;
    }

    public String body() {
        return body;
    }

    public Map<String, Object> payload() {
        return payload;
    }

    public String sourceEvent() {
        return sourceEvent;
    }

    public String dedupeKey() {
        return dedupeKey;
    }

    public boolean backdated() {
        return backdated;
    }

    public boolean retracted() {
        return retracted;
    }

    public Actor retractedBy() {
        return retractedBy;
    }

    public Instant retractedAt() {
        return retractedAt;
    }

    public String retractReason() {
        return retractReason;
    }

    public Instant editedAt() {
        return editedAt;
    }

    public Actor editedBy() {
        return editedBy;
    }

    public long version() {
        return version;
    }

    public Instant changedAt() {
        return changedAt;
    }

    public List<Annotation> annotations() {
        return annotations;
    }

    public String evidenceId() {
        Object e = payload.get("evidenceId");
        return type == TimelineEntryType.EVIDENCE && e != null ? e.toString() : null;
    }

    public Snapshot snapshot() {
        return new Snapshot(id, orgId, incidentId, sequence, type, origin, occurredAt, recordedAt, actor, title, body, payload, sourceEvent,
                dedupeKey, backdated, retracted, retractedBy, retractedAt, retractReason, editedAt, editedBy, version, changedAt, annotations);
    }

    public TimelineEntryView view() {
        return new TimelineEntryView(id, orgId, incidentId, sequence, type, origin, occurredAt, recordedAt, actor, title, body, payload,
                sourceEvent, backdated, retracted, retractedBy, retractedAt, retractReason, editedAt, editedBy, version,
                annotations.stream().map(Annotation::view).toList());
    }
}
