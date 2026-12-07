package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.AlertId;
import com.firebreak.incident.api.AlertState;
import com.firebreak.incident.api.AlertView;
import com.firebreak.incident.api.DeclineReason;
import com.firebreak.incident.api.IncidentMemberView;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.IngestAlert;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.ReportProblem;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.TriageItemView;
import com.firebreak.incident.api.TriageOrigin;
import com.firebreak.incident.api.TriageService;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.AlertStateChanged;
import com.firebreak.incident.api.events.AlertsLinked;
import com.firebreak.incident.api.events.IncidentDeclared;
import com.firebreak.incident.api.events.TriageItemCreated;
import com.firebreak.incident.api.events.TriageItemDeclined;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.persistence.AlertRepository;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.MemberRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Alert ingest and the triage inbox (specs 3.5). A triage item is an incident in DETECTED. Promote, merge and dismiss are
 * guarded by the item version, so of two parallel decisions on one item exactly one wins and the other gets 409.
 */
@Service
public class TriageServiceImpl implements TriageService {

    private static final int INGEST_ATTEMPTS = 3;

    private final IncidentRepository incidents;
    private final AlertRepository alerts;
    private final MemberRepository members;
    private final IncidentGate gate;
    private final IncidentViews views;
    private final References refs;
    private final AccessPolicy access;
    private final Directory directory;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;

    public TriageServiceImpl(IncidentRepository incidents, AlertRepository alerts, MemberRepository members, IncidentGate gate,
            IncidentViews views, References refs, AccessPolicy access, Directory directory, Caller caller, UnitOfWork uow,
            AuditRecorder audit, Clock clock) {
        this.incidents = incidents;
        this.alerts = alerts;
        this.members = members;
        this.gate = gate;
        this.views = views;
        this.refs = refs;
        this.access = access;
        this.directory = directory;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ ingest

    @Override
    public AlertView ingest(IngestAlert cmd) {
        if (cmd == null || cmd.source() == null) {
            throw Check.invalid("source: is required");
        }
        String fingerprint = Check.required("fingerprint", cmd.fingerprint(), 500);
        if (cmd.state() == null) {
            throw Check.invalid("state: is required");
        }
        OrgId org = caller.org();
        Actor actor = caller.actor();
        for (int attempt = 1;; attempt++) {
            try {
                return uow.run(out -> ingestOnce(out, org, actor, cmd, fingerprint));
            } catch (DuplicateKeyException e) {
                // Another delivery of the same alert won the race; run again, now as an update of its alert.
                if (attempt >= INGEST_ATTEMPTS) {
                    throw e;
                }
            }
        }
    }

    private AlertView ingestOnce(Outbox out, OrgId org, Actor actor, IngestAlert cmd, String fingerprint) {
        Instant now = clock.instant();
        var existing = alerts.findOpen(org, cmd.source(), fingerprint);
        if (existing.isPresent()) {
            AlertView a = existing.get();
            Instant lastSeen = now.isAfter(a.lastSeenAt()) ? now : a.lastSeenAt();
            Instant resolvedAt = cmd.state() == AlertState.RESOLVED ? (a.resolvedAt() != null ? a.resolvedAt() : now) : null;
            alerts.updateState(a.id(), cmd.state(), lastSeen, resolvedAt);
            out.add(new AlertStateChanged(UUID.randomUUID(), org, now, a.incidentId(), actor, a.id(), cmd.state(), a.sourceUrl(), lastSeen));
            Map<String, Object> before = alertJson(a);
            AlertView after = new AlertView(a.id(), a.source(), a.fingerprint(), a.title(), cmd.state(), a.sourceUrl(), a.labels(),
                    a.serviceIds(), a.incidentId(), a.firstSeenAt(), lastSeen, resolvedAt);
            audit.record(out, org, actor, AuditRecorder.INCIDENT, a.incidentId().value(), AuditEvent.Action.UPDATED, before,
                    alertJson(after));
            return after;
        }
        if (cmd.state() != AlertState.FIRING) {
            return null;
        }
        String title = cmd.title() == null || cmd.title().isBlank() ? "Alert " + fingerprint : cmd.title().trim();
        String itemTitle = truncate(title, Check.TITLE_MAX);
        Instant first = cmd.firstSeenAt() == null || cmd.firstSeenAt().isAfter(now) ? now : cmd.firstSeenAt();
        Set<ServiceId> services = cmd.serviceIds() == null ? Set.of() : cmd.serviceIds();
        Incident item = Incident.detected(org, itemTitle, TriageOrigin.ALERT, services, first, null, null, now);
        incidents.insert(item);
        AlertView alert = new AlertView(new AlertId(UUID.randomUUID()), cmd.source(), fingerprint, truncate(title, 1000), AlertState.FIRING,
                cmd.sourceUrl(), cmd.labels(), services, item.id(), first, now, null);
        alerts.insert(org, alert, cmd.description(), cmd.payloadJson());
        out.add(new TriageItemCreated(UUID.randomUUID(), org, now, item.id(), actor, itemTitle, TriageOrigin.ALERT, alert.id(),
                cmd.source(), null, services, first));
        audit.record(out, org, actor, AuditRecorder.INCIDENT, item.id().value(), AuditEvent.Action.CREATED, null, AuditRecorder.of(item));
        return alert;
    }

    // ------------------------------------------------------------------ report and inbox

    @Override
    public TriageItemView report(ReportProblem cmd) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.VIEW_INCIDENTS);
        if (cmd == null) {
            throw Check.invalid("body: is required");
        }
        String title = Check.required("title", cmd.title(), Check.TITLE_MAX);
        String text = Check.optional("text", cmd.text(), Check.REPORT_MAX);
        Set<ServiceId> services = refs.services(org, cmd.affectedServiceIds());
        Instant now = clock.instant();
        Check.notFuture("detectedAt", cmd.detectedAt(), now);
        UserId reporter = cmd.reportedBy() != null ? cmd.reportedBy() : (actor instanceof Actor.UserActor u ? u.userId() : null);
        if (cmd.reportedBy() != null && directory.user(org, cmd.reportedBy()).isEmpty()) {
            throw Check.invalid("reportedBy: not a user of this organisation");
        }
        return uow.run(out -> {
            Instant at = clock.instant();
            Instant detected = cmd.detectedAt() == null ? at : cmd.detectedAt();
            Incident item = Incident.detected(org, title, TriageOrigin.REPORT, services, detected, reporter, text, at);
            incidents.insert(item);
            out.add(new TriageItemCreated(UUID.randomUUID(), org, at, item.id(), actor, title, TriageOrigin.REPORT, null, null, reporter,
                    services, detected));
            audit.record(out, org, actor, AuditRecorder.INCIDENT, item.id().value(), AuditEvent.Action.CREATED, null,
                    AuditRecorder.of(item));
            return triageView(item, List.of());
        });
    }

    @Override
    public Page<TriageItemView> listOpen(PageRequest page) {
        OrgId org = caller.org();
        access.require(org, caller.actor(), Capability.DECLARE_INCIDENT);
        var rows = incidents.openTriage(org, page.page(), page.size());
        Map<IncidentId, List<AlertView>> byItem = alerts.byIncidents(rows.items().stream().map(Incident::id).toList());
        List<TriageItemView> items = rows.items().stream().map(i -> triageView(i, byItem.getOrDefault(i.id(), List.of()))).toList();
        return new Page<>(items, page.page(), page.size(), rows.total());
    }

    @Override
    public TriageItemView get(IncidentId triageId) {
        OrgId org = caller.org();
        access.require(org, caller.actor(), Capability.DECLARE_INCIDENT);
        Incident item = incidents.find(org, triageId).filter(i -> i.state() == com.firebreak.incident.api.IncidentState.DETECTED)
                .orElseThrow(() -> new NotFoundException("Triage item not found"));
        return triageView(item, alerts.byIncident(triageId));
    }

    private static TriageItemView triageView(Incident i, List<AlertView> alertViews) {
        boolean allResolved = !alertViews.isEmpty() && alertViews.stream().allMatch(a -> a.state() == AlertState.RESOLVED);
        return new TriageItemView(i.id(), i.title(), i.triageOrigin(), i.services(), i.detectedAt(), i.reportedBy(), i.reportText(),
                alertViews, allResolved, null, i.version());
    }

    // ------------------------------------------------------------------ promote, merge, dismiss

    @Override
    public IncidentView promote(IncidentId triageId, SeverityId severityId, String title, IncidentTypeId typeId, Visibility visibility,
            Set<ServiceId> affectedServiceIds) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.DECLARE_INCIDENT);
        SeverityView severity = refs.activeSeverity(org, severityId);
        IncidentTypeView type = refs.activeType(org, typeId);
        String newTitle = title == null ? null : Check.required("title", title, Check.TITLE_MAX);
        Set<ServiceId> services = affectedServiceIds == null ? null : refs.services(org, affectedServiceIds);
        UserId promoter = actor instanceof Actor.UserActor u ? u.userId() : null;
        if (promoter == null) {
            throw Check.invalid("declaredBy: promotion needs a user");
        }
        return uow.run(out -> {
            Incident item = incidents.find(org, triageId).orElseThrow(() -> new NotFoundException("Triage item not found"));
            long version = item.version();
            List<AlertView> linked = alerts.byIncident(triageId);
            Instant now = clock.instant();
            Instant detected = linked.stream().map(AlertView::firstSeenAt).min(Comparator.naturalOrder()).orElse(item.detectedAt());
            Map<String, Object> before = AuditRecorder.of(item);
            long number = incidents.nextNumber(org);
            item.promote(severity.id(), newTitle, type == null ? null : type.id(), References.visibility(visibility, type), services,
                    promoter, number, detected, now);
            save(item, version);
            members.insertIfAbsent(org, triageId, new IncidentMemberView(promoter, MemberSource.DECLARER, null, actor, now));
            out.add(new IncidentDeclared(UUID.randomUUID(), org, now, triageId, actor, number, item.title(), severity.id(), severity.rank(),
                    item.typeId(), item.visibility(), item.services(), promoter, item.declarationSource(),
                    linked.stream().map(AlertView::id).toList(), null, item.detectedAt(), now));
            audit.record(out, org, actor, AuditRecorder.INCIDENT, triageId.value(), AuditEvent.Action.UPDATED, before, AuditRecorder.of(item));
            return views.of(item);
        });
    }

    @Override
    public void merge(IncidentId triageId, IncidentId targetId) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.DECLARE_INCIDENT);
        if (targetId == null) {
            throw Check.invalid("targetIncidentId: is required");
        }
        uow.run(out -> {
            Incident item = incidents.find(org, triageId).orElseThrow(() -> new NotFoundException("Triage item not found"));
            Incident target = gate.editable(targetId);
            if (target.id().equals(item.id())) {
                throw ConflictException.withCode("MERGE_INTO_SELF", "A triage item cannot be merged into itself");
            }
            if (!target.state().isActive()) {
                throw ConflictException.withCode("TARGET_NOT_ACTIVE", "The incident to merge into is not active");
            }
            long version = item.version();
            Instant now = clock.instant();
            Map<String, Object> before = AuditRecorder.of(item);
            item.decline(DeclineReason.MERGED, targetId, now);
            save(item, version);
            List<AlertId> moved = alerts.moveAll(triageId, targetId);
            out.add(new TriageItemDeclined(UUID.randomUUID(), org, now, triageId, actor, DeclineReason.MERGED, targetId, moved));
            if (!moved.isEmpty()) {
                out.add(new AlertsLinked(UUID.randomUUID(), org, now, targetId, actor, moved));
            }
            audit.record(out, org, actor, AuditRecorder.INCIDENT, triageId.value(), AuditEvent.Action.UPDATED, before, AuditRecorder.of(item));
            return null;
        });
    }

    @Override
    public void dismiss(IncidentId triageId, DeclineReason reason, String note) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.DECLARE_INCIDENT);
        if (reason != DeclineReason.FALSE_ALARM && reason != DeclineReason.NOT_AN_INCIDENT) {
            throw Check.invalid("reason: must be FALSE_ALARM or NOT_AN_INCIDENT");
        }
        String why = Check.optional("note", note, Check.NOTE_MAX);
        uow.run(out -> {
            Incident item = incidents.find(org, triageId).orElseThrow(() -> new NotFoundException("Triage item not found"));
            long version = item.version();
            Instant now = clock.instant();
            Map<String, Object> before = AuditRecorder.of(item);
            item.decline(reason, null, now);
            save(item, version);
            alerts.releaseOpenKeys(triageId);
            out.add(new TriageItemDeclined(UUID.randomUUID(), org, now, triageId, actor, reason, null, List.of()));
            Map<String, Object> after = new LinkedHashMap<>(AuditRecorder.of(item));
            if (why != null) {
                after.put("note", why);
            }
            audit.record(out, org, actor, AuditRecorder.INCIDENT, triageId.value(), AuditEvent.Action.UPDATED, before, after);
            return null;
        });
    }

    // ------------------------------------------------------------------ helpers

    private void save(Incident i, long expectedVersion) {
        if (!incidents.update(i, expectedVersion)) {
            throw ConflictException.withCode("VERSION_CONFLICT", "The triage item was changed by someone else; reload and retry");
        }
    }

    private static String truncate(String s, int max) {
        return s.codePointCount(0, s.length()) <= max ? s : s.substring(0, s.offsetByCodePoints(0, max));
    }

    private static Map<String, Object> alertJson(AlertView a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alertId", a.id().value().toString());
        m.put("state", a.state().name());
        m.put("lastSeenAt", a.lastSeenAt().toString());
        m.put("resolvedAt", a.resolvedAt() == null ? null : a.resolvedAt().toString());
        return m;
    }
}
