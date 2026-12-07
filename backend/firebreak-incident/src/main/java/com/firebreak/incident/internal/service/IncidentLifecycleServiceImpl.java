package com.firebreak.incident.internal.service;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.incident.api.IncidentLifecycleService;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.KeyTimestamps;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.AffectedServicesChanged;
import com.firebreak.incident.api.events.IncidentDetailsUpdated;
import com.firebreak.incident.api.events.IncidentSeverityChanged;
import com.firebreak.incident.api.events.IncidentStateChanged;
import com.firebreak.incident.api.events.IncidentVisibilityChanged;
import com.firebreak.incident.api.events.KeyTimestampsCorrected;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.domain.PirPolicy;
import com.firebreak.incident.internal.persistence.AlertRepository;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.SeverityRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * State changes and edits of a declared incident (specs 3.6, 3.7). Each write loads the incident under the access rules,
 * checks the version the caller saw, changes the aggregate, saves it (guarded by version) and publishes one domain event
 * and one audit event, all in one transaction. A change that changes nothing publishes nothing.
 */
@Service
public class IncidentLifecycleServiceImpl implements IncidentLifecycleService {

    private final IncidentRepository incidents;
    private final SeverityRepository severities;
    private final AlertRepository alerts;
    private final IncidentGate gate;
    private final IncidentViews views;
    private final References refs;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;

    public IncidentLifecycleServiceImpl(IncidentRepository incidents, SeverityRepository severities, AlertRepository alerts,
            IncidentGate gate, IncidentViews views, References refs, Caller caller, UnitOfWork uow, AuditRecorder audit, Clock clock) {
        this.incidents = incidents;
        this.severities = severities;
        this.alerts = alerts;
        this.gate = gate;
        this.views = views;
        this.refs = refs;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ state changes

    @Override
    public IncidentView transition(IncidentId id, IncidentState to, String reason, boolean falseAlarm, long version) {
        if (to == null) {
            throw Check.invalid("to: is required");
        }
        String why = Check.optional("reason", reason, Check.NOTE_MAX);
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            Incident.TransitionResult r = i.transition(to, why, falseAlarm, now);
            save(i, version);
            publishState(out, i, caller.actor(), r.from(), why, r.reopened(), now, before);
            return views.of(i);
        });
    }

    @Override
    public IncidentView closeWithoutPir(IncidentId id, String note, long version) {
        String why = Check.optional("note", note, Check.NOTE_MAX);
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            i.closeWithoutPir(pirRequired(i), now);
            save(i, version);
            alerts.releaseOpenKeys(id);
            publishState(out, i, caller.actor(), IncidentState.RESOLVED, why, false, now, before);
            return views.of(i);
        });
    }

    @Override
    public boolean isPirRequired(IncidentId id) {
        return pirRequired(gate.system(id));
    }

    @Override
    public IncidentView startReview(IncidentId id) {
        return uow.run(out -> {
            Incident i = gate.system(id);
            Actor actor = systemActor();
            Map<String, Object> before = AuditRecorder.of(i);
            long version = i.version();
            Instant now = clock.instant();
            i.startReview(now);
            save(i, version);
            publishState(out, i, actor, IncidentState.RESOLVED, null, false, now, before);
            return views.of(i);
        });
    }

    @Override
    public IncidentView close(IncidentId id) {
        return uow.run(out -> {
            Incident i = gate.system(id);
            Actor actor = systemActor();
            Map<String, Object> before = AuditRecorder.of(i);
            long version = i.version();
            Instant now = clock.instant();
            i.close(now);
            save(i, version);
            alerts.releaseOpenKeys(id);
            publishState(out, i, actor, IncidentState.POST_INCIDENT_REVIEW, null, false, now, before);
            return views.of(i);
        });
    }

    private void publishState(Outbox out, Incident i, Actor actor, IncidentState from, String reason, boolean reopened, Instant now,
            Map<String, Object> before) {
        out.add(new IncidentStateChanged(UUID.randomUUID(), i.orgId(), now, i.id(), actor, from, i.state(), reason, reopened,
                i.severityId(), i.visibility(), i.falseAlarm(), pirRequired(i), i.closedWithoutPir()));
        audit.record(out, i.orgId(), actor, AuditRecorder.INCIDENT, i.id().value(), AuditEvent.Action.UPDATED, before,
                AuditRecorder.of(i));
    }

    private boolean pirRequired(Incident i) {
        Boolean flag = i.severityId() == null ? null
                : severities.find(i.orgId(), i.severityId()).map(SeverityView::pirRequired).orElse(null);
        return PirPolicy.isRequired(flag, i.falseAlarm());
    }

    private Actor systemActor() {
        return caller.present() ? caller.actor() : new Actor.SystemActor("pir");
    }

    // ------------------------------------------------------------------ edits

    @Override
    public IncidentView changeSeverity(IncidentId id, SeverityId severity, String reason, long version) {
        String why = Check.optional("reason", reason, Check.NOTE_MAX);
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            SeverityView to = refs.activeSeverity(i.orgId(), severity);
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            SeverityId old = i.changeSeverity(to.id(), now);
            if (old == null) {
                return views.of(i);
            }
            save(i, version);
            int fromRank = severities.find(i.orgId(), old).map(SeverityView::rank).orElse(0);
            Actor actor = caller.actor();
            out.add(new IncidentSeverityChanged(UUID.randomUUID(), i.orgId(), now, id, actor, old, to.id(), fromRank, to.rank(), why));
            audit.record(out, i.orgId(), actor, AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, before,
                    withReason(AuditRecorder.of(i), why));
            return views.of(i);
        });
    }

    @Override
    public IncidentView updateDetails(IncidentId id, String title, IncidentTypeId typeId, long version) {
        String newTitle = Check.required("title", title, Check.TITLE_MAX);
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            if (typeId != null && !typeId.equals(i.typeId())) {
                refs.activeType(i.orgId(), typeId);
            }
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            if (!i.updateDetails(newTitle, typeId, now)) {
                return views.of(i);
            }
            save(i, version);
            Actor actor = caller.actor();
            out.add(new IncidentDetailsUpdated(UUID.randomUUID(), i.orgId(), now, id, actor, i.title(), i.typeId()));
            audit.record(out, i.orgId(), actor, AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, before, AuditRecorder.of(i));
            return views.of(i);
        });
    }

    @Override
    public IncidentView setAffectedServices(IncidentId id, Set<ServiceId> services, long version) {
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            Set<ServiceId> wanted = refs.services(i.orgId(), services);
            Set<ServiceId> previous = i.services();
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            if (!i.setServices(wanted, now)) {
                return views.of(i);
            }
            save(i, version);
            Set<ServiceId> added = new HashSet<>(wanted);
            added.removeAll(previous);
            Set<ServiceId> removed = new HashSet<>(previous);
            removed.removeAll(wanted);
            Actor actor = caller.actor();
            out.add(new AffectedServicesChanged(UUID.randomUUID(), i.orgId(), now, id, actor, added, removed, wanted));
            audit.record(out, i.orgId(), actor, AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, before, AuditRecorder.of(i));
            return views.of(i);
        });
    }

    @Override
    public IncidentView setVisibility(IncidentId id, Visibility visibility, long version) {
        if (visibility == null) {
            throw Check.invalid("visibility: is required");
        }
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            Visibility old = i.setVisibility(visibility, now);
            if (old == null) {
                return views.of(i);
            }
            save(i, version);
            Actor actor = caller.actor();
            out.add(new IncidentVisibilityChanged(UUID.randomUUID(), i.orgId(), now, id, actor, old, visibility));
            audit.record(out, i.orgId(), actor, AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, before, AuditRecorder.of(i));
            return views.of(i);
        });
    }

    @Override
    public IncidentView correctTimestamps(IncidentId id, KeyTimestamps corrected, String reason, long version) {
        if (corrected == null) {
            throw Check.invalid("body: is required");
        }
        if (corrected.declaredAt() != null || corrected.closedAt() != null) {
            throw Check.invalid("declaredAt, closedAt: cannot be corrected");
        }
        String why = Check.optional("reason", reason, Check.NOTE_MAX);
        return uow.run(out -> {
            Incident i = gate.editable(id);
            Check.version(version, i.version());
            Map<String, Object> before = AuditRecorder.of(i);
            Instant now = clock.instant();
            var changes = i.correct(corrected.detectedAt(), corrected.mitigatedAt(), corrected.resolvedAt(), now);
            if (changes.isEmpty()) {
                return views.of(i);
            }
            save(i, version);
            Actor actor = caller.actor();
            for (Incident.TimestampChange c : changes) {
                out.add(new KeyTimestampsCorrected(UUID.randomUUID(), i.orgId(), now, id, actor, c.field(), c.oldValue(), c.newValue()));
            }
            audit.record(out, i.orgId(), actor, AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, before,
                    withReason(AuditRecorder.of(i), why));
            return views.of(i);
        });
    }

    // ------------------------------------------------------------------ helpers

    private void save(Incident i, long expectedVersion) {
        if (!incidents.update(i, expectedVersion)) {
            throw ConflictException.withCode("VERSION_CONFLICT", "The incident was changed by someone else; reload and retry");
        }
    }

    private static Map<String, Object> withReason(Map<String, Object> after, String reason) {
        if (reason == null) {
            return after;
        }
        Map<String, Object> m = new LinkedHashMap<>(after);
        m.put("reason", reason);
        return m;
    }

    @SuppressWarnings("unused")
    private OrgId org() {
        return caller.org();
    }
}
