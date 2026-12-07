package com.firebreak.timeline.api;

import com.firebreak.common.IncidentId;

/**
 * Commands on the timeline. The actor and organisation come from the RequestContext, except for pinMessage and unpinMessage
 * (called by integrations) which carry them. Access (who may write to which incident) is decided by the web layer; this
 * service assumes an allowed caller.
 *
 * <p>Failures: invalid input is a ValidationException; an unknown entry (or one of another incident) a NotFoundException; a
 * stale version or an illegal state (retracting an automatic entry, changing a retracted one) a ConflictException.
 */
public interface TimelineService {

    /** Always a NOTE with origin MANUAL (T8); occurredAt defaults to now and may be back-dated but not in the future (T6). */
    TimelineEntryView addManualEntry(IncidentId id, AddManualEntry cmd);

    /** Idempotent per message: pinning again returns the existing entry; pinning a retracted one restores it. */
    TimelineEntryView pinMessage(PinMessage cmd);

    /** The pin reaction was removed: retracts the pinned entry. A message that was never pinned is ignored. */
    void unpinMessage(UnpinMessage cmd);

    /** Needs the version the caller last saw (optimistic locking). An edit that changes nothing changes nothing. */
    TimelineEntryView editEntry(IncidentId id, TimelineEntryId entry, EditEntry cmd, long expectedVersion);

    /** Any origin may be annotated; the author is the calling user. */
    AnnotationView annotate(IncidentId id, TimelineEntryId entry, String text);

    /** Only the author may edit an annotation. */
    AnnotationView editAnnotation(IncidentId id, TimelineEntryId entry, AnnotationId annotation, String text);

    /** Manual and pinned entries only (T5); the row is kept and hidden by default. Retracting twice changes nothing. */
    void retractEntry(IncidentId id, TimelineEntryId entry, String reason);
}
