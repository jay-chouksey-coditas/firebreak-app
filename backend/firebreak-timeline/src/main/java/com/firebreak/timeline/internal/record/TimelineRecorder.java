package com.firebreak.timeline.internal.record;

import com.firebreak.common.IncidentEvent;
import com.firebreak.timeline.api.TimelineEntryType;
import com.firebreak.timeline.internal.command.TimelineEvents;
import com.firebreak.timeline.internal.command.TimelineUnitOfWork;
import com.firebreak.timeline.internal.domain.TimelineEntry;
import com.firebreak.timeline.internal.domain.Truncator;
import com.firebreak.timeline.internal.persistence.RedactionTombstones;
import com.firebreak.timeline.internal.persistence.TimelineEntryRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records every {@link IncidentEvent} of the other modules as a timeline entry (FR-DOC-01, specs 6.1). One listener for the
 * whole interface:
 * <ol>
 *   <li>An event that reports {@code timelineVisible() == false} is skipped first: no entry, no counter (decision G2).
 *       This also keeps the timeline from recording its own events.
 *   <li>A class marked as handled elsewhere (evidence redaction) is skipped too.
 *   <li>A registered mapper makes the content; anything else falls to the unknown-event rule (OTHER).
 *   <li>The entry is inserted with the event id as dedupe key, so a redelivery changes nothing (T7).
 *   <li>For a newly recorded event the lifecycle hooks run (key timestamps), in the same transaction.
 * </ol>
 * Everything runs in one transaction: a failing mapper, port or insert leaves no entry, no event and no audit.
 */
@Component
public class TimelineRecorder {

    public enum Outcome { RECORDED, DUPLICATE, SKIPPED_HIDDEN, SKIPPED_SUPPRESSED }

    private final EntryMapperRegistry registry;
    private final UnknownEventMapper unknown;
    private final UnmappedEventMetrics metrics;
    private final TimelineEntryRepository entries;
    private final RedactionTombstones tombstones;
    private final TimelineEvents events;
    private final TimelineUnitOfWork uow;
    private final List<LifecycleHook> hooks;
    private final Clock clock;
    private final JsonMapper json;

    public TimelineRecorder(EntryMapperRegistry registry, UnknownEventMapper unknown, UnmappedEventMetrics metrics, TimelineEntryRepository entries,
            RedactionTombstones tombstones, TimelineEvents events, TimelineUnitOfWork uow, List<LifecycleHook> hooks, Clock clock, JsonMapper json) {
        this.registry = registry;
        this.unknown = unknown;
        this.metrics = metrics;
        this.entries = entries;
        this.tombstones = tombstones;
        this.events = events;
        this.uow = uow;
        this.hooks = hooks;
        this.clock = clock;
        this.json = json;
    }

    /** Runs after the publisher committed, in its own transaction, without a request (Spring Modulith). */
    @ApplicationModuleListener
    void on(IncidentEvent event) {
        record(event);
    }

    public Outcome record(IncidentEvent event) {
        if (!event.timelineVisible()) {
            return Outcome.SKIPPED_HIDDEN;
        }
        if (registry.isSuppressed(event.getClass())) {
            return Outcome.SKIPPED_SUPPRESSED;
        }
        return uow.run(out -> {
            Optional<? extends EntryMapper<?>> mapper = registry.find(event.getClass());
            boolean mapped = mapper.isPresent();
            MappedEntry content = mapped ? apply(mapper.get(), event) : unknown.map(event);

            TimelineEntry entry = TimelineEntry.automatic(event.orgId(), event.incidentId(), event.actor(), content.type(), content.title(),
                    content.body(), Truncator.payload(content.payload(), json), event.occurredAt(), event.getClass().getName(),
                    event.eventId().toString(), clock);
            if (entry.type() == TimelineEntryType.EVIDENCE && entry.evidenceId() != null && tombstones.exists(event.orgId(), entry.evidenceId())) {
                entry.scrubEvidenceOnCreate();
            }
            TimelineEntryRepository.InsertResult result = entries.insert(entry);
            if (result.duplicate()) {
                return Outcome.DUPLICATE;
            }
            events.created(out, entry);
            for (LifecycleHook hook : hooks) {
                hook.onLifecycle(event, out);
            }
            if (!mapped) {
                metrics.unmapped(event.getClass());
            }
            return Outcome.RECORDED;
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static MappedEntry apply(EntryMapper mapper, IncidentEvent event) {
        return mapper.map(event);
    }
}
