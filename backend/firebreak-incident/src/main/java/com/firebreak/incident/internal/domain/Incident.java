package com.firebreak.incident.internal.domain;

import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.incident.api.DeclarationSource;
import com.firebreak.incident.api.DeclineReason;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.TriageOrigin;
import com.firebreak.incident.api.Visibility;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The incident aggregate (specs 3.1). A triage item is an incident in DETECTED. Pure domain: no database, no clock;
 * every behaviour takes the time it should use, and fails with a common exception when a rule is broken.
 */
public final class Incident {

    /** Every persisted column, for the repository. External links are stored separately. */
    public record Snapshot(IncidentId id, OrgId orgId, Long number, String title, IncidentTypeId typeId, SeverityId severityId,
            IncidentState state, Visibility visibility, Set<ServiceId> services, UserId declaredBy,
            DeclarationSource declarationSource, TriageOrigin triageOrigin, UserId reportedBy, String reportText,
            DeclineReason declineReason, boolean falseAlarm, boolean closedWithoutPir, IncidentId mergedIntoId,
            Instant detectedAt, Instant declaredAt, Instant mitigatedAt, Instant resolvedAt, Instant closedAt,
            int reopenCount, long version, Instant createdAt, Instant updatedAt) {
    }

    /** What a state change did. */
    public record TransitionResult(IncidentState from, boolean reopened) {
    }

    /** One corrected timestamp. */
    public record TimestampChange(String field, Instant oldValue, Instant newValue) {
    }

    private final IncidentId id;
    private final OrgId orgId;
    private Long number;
    private String title;
    private IncidentTypeId typeId;
    private SeverityId severityId;
    private IncidentState state;
    private Visibility visibility;
    private Set<ServiceId> services;
    private UserId declaredBy;
    private DeclarationSource declarationSource;
    private final TriageOrigin triageOrigin;
    private final UserId reportedBy;
    private final String reportText;
    private DeclineReason declineReason;
    private boolean falseAlarm;
    private boolean closedWithoutPir;
    private IncidentId mergedIntoId;
    private Instant detectedAt;
    private Instant declaredAt;
    private Instant mitigatedAt;
    private Instant resolvedAt;
    private Instant closedAt;
    private int reopenCount;
    private long version;
    private final Instant createdAt;
    private Instant updatedAt;

    private Incident(Snapshot s) {
        this.id = s.id();
        this.orgId = s.orgId();
        this.number = s.number();
        this.title = s.title();
        this.typeId = s.typeId();
        this.severityId = s.severityId();
        this.state = s.state();
        this.visibility = s.visibility();
        this.services = new LinkedHashSet<>(s.services());
        this.declaredBy = s.declaredBy();
        this.declarationSource = s.declarationSource();
        this.triageOrigin = s.triageOrigin();
        this.reportedBy = s.reportedBy();
        this.reportText = s.reportText();
        this.declineReason = s.declineReason();
        this.falseAlarm = s.falseAlarm();
        this.closedWithoutPir = s.closedWithoutPir();
        this.mergedIntoId = s.mergedIntoId();
        this.detectedAt = s.detectedAt();
        this.declaredAt = s.declaredAt();
        this.mitigatedAt = s.mitigatedAt();
        this.resolvedAt = s.resolvedAt();
        this.closedAt = s.closedAt();
        this.reopenCount = s.reopenCount();
        this.version = s.version();
        this.createdAt = s.createdAt();
        this.updatedAt = s.updatedAt();
    }

    public static Incident restore(Snapshot s) {
        return new Incident(s);
    }

    /** A new DECLARED incident. {@code detectedAt} null means "at declaration". */
    public static Incident declare(OrgId org, String title, SeverityId severity, IncidentTypeId type, Set<ServiceId> services,
            Visibility visibility, UserId declaredBy, DeclarationSource source, long number, Instant detectedAt, Instant now) {
        Instant detected = detectedAt == null ? now : detectedAt;
        if (detected.isAfter(now)) {
            throw new ValidationException("Invalid request", List.of("detectedAt: must not be in the future"));
        }
        return new Incident(new Snapshot(new IncidentId(UUID.randomUUID()), org, number, title, type, severity,
                IncidentState.DECLARED, visibility, services, declaredBy, source, null, null, null, null, false, false, null,
                detected, now, null, null, null, 0, 0, now, now));
    }

    /** A new triage item (DETECTED), from an alert or a manual report. */
    public static Incident detected(OrgId org, String title, TriageOrigin origin, Set<ServiceId> services, Instant detectedAt,
            UserId reportedBy, String reportText, Instant now) {
        return new Incident(new Snapshot(new IncidentId(UUID.randomUUID()), org, null, title, null, null,
                IncidentState.DETECTED, Visibility.STANDARD, services, null, null, origin, reportedBy, reportText, null, false,
                false, null, detectedAt, null, null, null, null, 0, 0, now, now));
    }

    public Snapshot snapshot() {
        return new Snapshot(id, orgId, number, title, typeId, severityId, state, visibility, Set.copyOf(services), declaredBy,
                declarationSource, triageOrigin, reportedBy, reportText, declineReason, falseAlarm, closedWithoutPir,
                mergedIntoId, detectedAt, declaredAt, mitigatedAt, resolvedAt, closedAt, reopenCount, version, createdAt,
                updatedAt);
    }

    // ------------------------------------------------------------------ lifecycle

    /** Moves between states through the rules a user may use (REST). */
    public TransitionResult transition(IncidentState to, String reason, boolean falseAlarmFlag, Instant now) {
        if (!TransitionRules.isAllowed(state, to)) {
            throw ConflictException.withCode("INVALID_TRANSITION", "The incident cannot move from " + state + " to " + to);
        }
        boolean reopen = TransitionRules.isReopen(state, to);
        if (falseAlarmFlag && to != IncidentState.RESOLVED) {
            throw new ValidationException("Invalid request", List.of("falseAlarm: only valid when resolving"));
        }
        if (reopen && (reason == null || reason.isBlank())) {
            throw new ValidationException("Invalid request", List.of("reason: required to re-open an incident"));
        }
        IncidentState from = state;
        if (reopen) {
            resolvedAt = null;
            if (to != IncidentState.MITIGATED) {
                mitigatedAt = null;
            }
            falseAlarm = false;
            reopenCount++;
        }
        if (to == IncidentState.MITIGATED && mitigatedAt == null) {
            mitigatedAt = now;
        }
        if (to == IncidentState.RESOLVED) {
            resolvedAt = now;
            if (mitigatedAt == null) {
                mitigatedAt = now;
            }
            falseAlarm = falseAlarmFlag;
        }
        state = to;
        touch(now);
        return new TransitionResult(from, reopen);
    }

    /** RESOLVED to POST_INCIDENT_REVIEW (pir only). */
    public void startReview(Instant now) {
        if (state != IncidentState.RESOLVED) {
            throw ConflictException.withCode("INVALID_TRANSITION", "A review can only start from RESOLVED");
        }
        state = IncidentState.POST_INCIDENT_REVIEW;
        touch(now);
    }

    /** POST_INCIDENT_REVIEW to CLOSED (pir only). */
    public void close(Instant now) {
        if (state != IncidentState.POST_INCIDENT_REVIEW) {
            throw ConflictException.withCode("INVALID_TRANSITION", "Only an incident in review can be closed through its PIR");
        }
        state = IncidentState.CLOSED;
        closedAt = now;
        closedWithoutPir = false;
        touch(now);
    }

    /** RESOLVED to CLOSED when no PIR is required (decision C5). */
    public void closeWithoutPir(boolean pirRequired, Instant now) {
        if (state != IncidentState.RESOLVED) {
            throw ConflictException.withCode("INVALID_TRANSITION", "Only a resolved incident can be closed without a PIR");
        }
        if (pirRequired) {
            throw ConflictException.withCode("PIR_REQUIRED", "This incident needs a post-incident review before it can close");
        }
        state = IncidentState.CLOSED;
        closedAt = now;
        closedWithoutPir = true;
        touch(now);
    }

    // ------------------------------------------------------------------ triage

    /** DETECTED to DECLARED. {@code detected} null keeps the current detection time. */
    public void promote(SeverityId severity, String newTitle, IncidentTypeId type, Visibility vis, Set<ServiceId> newServices,
            UserId by, long newNumber, Instant detected, Instant now) {
        requireState(IncidentState.DETECTED, "TRIAGE_ITEM_NOT_OPEN", "This triage item is no longer open");
        if (newTitle != null) {
            title = newTitle;
        }
        severityId = severity;
        typeId = type;
        visibility = vis;
        if (newServices != null) {
            services = new LinkedHashSet<>(newServices);
        }
        declaredBy = by;
        declarationSource = triageOrigin == TriageOrigin.REPORT ? DeclarationSource.REPORT_TRIAGE : DeclarationSource.ALERT_TRIAGE;
        number = newNumber;
        declaredAt = now;
        if (detected != null) {
            detectedAt = detected.isAfter(now) ? now : detected;
        }
        if (detectedAt == null || detectedAt.isAfter(now)) {
            detectedAt = now;
        }
        state = IncidentState.DECLARED;
        touch(now);
    }

    /** DETECTED to DECLINED (dismiss or merge). */
    public void decline(DeclineReason reason, IncidentId mergedInto, Instant now) {
        requireState(IncidentState.DETECTED, "TRIAGE_ITEM_NOT_OPEN", "This triage item is no longer open");
        state = IncidentState.DECLINED;
        declineReason = reason;
        mergedIntoId = mergedInto;
        touch(now);
    }

    // ------------------------------------------------------------------ edits

    /** @return true when something changed */
    public boolean updateDetails(String newTitle, IncidentTypeId newType, Instant now) {
        requireEditable();
        boolean changed = !newTitle.equals(title) || !java.util.Objects.equals(newType, typeId);
        title = newTitle;
        typeId = newType;
        if (changed) {
            touch(now);
        }
        return changed;
    }

    /** @return the previous severity, or null when nothing changed */
    public SeverityId changeSeverity(SeverityId newSeverity, Instant now) {
        requireEditable();
        if (newSeverity.equals(severityId)) {
            return null;
        }
        SeverityId old = severityId;
        severityId = newSeverity;
        touch(now);
        return old;
    }

    /** @return true when the set changed */
    public boolean setServices(Set<ServiceId> newServices, Instant now) {
        requireEditable();
        if (services.equals(newServices)) {
            return false;
        }
        services = new LinkedHashSet<>(newServices);
        touch(now);
        return true;
    }

    /** Allowed on terminal incidents too (membership and access stay manageable for the archive). */
    public Visibility setVisibility(Visibility newVisibility, Instant now) {
        if (state == IncidentState.DETECTED) {
            throw ConflictException.withCode("INCIDENT_NOT_DECLARED", "The triage item is not declared yet");
        }
        if (newVisibility == visibility) {
            return null;
        }
        Visibility old = visibility;
        visibility = newVisibility;
        touch(now);
        return old;
    }

    /** Corrects detected, mitigated and resolved times (null leaves one alone). Invariant 4 of specs 3.1. */
    public List<TimestampChange> correct(Instant newDetected, Instant newMitigated, Instant newResolved, Instant now) {
        requireEditable();
        List<TimestampChange> changes = new ArrayList<>();
        Instant d = apply("detectedAt", detectedAt, newDetected, changes);
        Instant m = apply("mitigatedAt", mitigatedAt, newMitigated, changes);
        Instant r = apply("resolvedAt", resolvedAt, newResolved, changes);
        if (changes.isEmpty()) {
            return changes;
        }
        checkOrder(d, declaredAt, m, r, closedAt, now);
        detectedAt = d;
        mitigatedAt = m;
        resolvedAt = r;
        touch(now);
        return changes;
    }

    private static Instant apply(String field, Instant current, Instant corrected, List<TimestampChange> changes) {
        if (corrected == null) {
            return current;
        }
        if (current == null) {
            throw new ValidationException("Invalid request", List.of(field + ": has no value to correct"));
        }
        if (!corrected.equals(current)) {
            changes.add(new TimestampChange(field, current, corrected));
        }
        return corrected;
    }

    private static void checkOrder(Instant detected, Instant declared, Instant mitigated, Instant resolved, Instant closed,
            Instant now) {
        String[] names = {"detectedAt", "declaredAt", "mitigatedAt", "resolvedAt", "closedAt"};
        Instant[] values = {detected, declared, mitigated, resolved, closed};
        Instant previous = null;
        String previousName = null;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == null) {
                continue;
            }
            if (values[i].isAfter(now)) {
                throw new ValidationException("Invalid request", List.of(names[i] + ": must not be in the future"));
            }
            if (previous != null && values[i].isBefore(previous)) {
                throw new ValidationException("Invalid request", List.of(names[i] + ": must not be before " + previousName));
            }
            previous = values[i];
            previousName = names[i];
        }
    }

    // ------------------------------------------------------------------ guards

    /** Declared incidents that are not terminal: DECLARED .. POST_INCIDENT_REVIEW. */
    private void requireEditable() {
        if (state == IncidentState.DETECTED) {
            throw ConflictException.withCode("INCIDENT_NOT_DECLARED", "The triage item is not declared yet");
        }
        if (state.isTerminal()) {
            throw ConflictException.withCode("INCIDENT_CLOSED", "A closed or declined incident can no longer be changed");
        }
    }

    private void requireState(IncidentState expected, String code, String message) {
        if (state != expected) {
            throw ConflictException.withCode(code, message);
        }
    }

    private void touch(Instant now) {
        updatedAt = now;
    }

    // ------------------------------------------------------------------ read

    public IncidentId id() {
        return id;
    }

    public OrgId orgId() {
        return orgId;
    }

    public Long number() {
        return number;
    }

    public String title() {
        return title;
    }

    public IncidentTypeId typeId() {
        return typeId;
    }

    public SeverityId severityId() {
        return severityId;
    }

    public IncidentState state() {
        return state;
    }

    public Visibility visibility() {
        return visibility;
    }

    public Set<ServiceId> services() {
        return Set.copyOf(services);
    }

    public TriageOrigin triageOrigin() {
        return triageOrigin;
    }

    public boolean falseAlarm() {
        return falseAlarm;
    }

    public boolean closedWithoutPir() {
        return closedWithoutPir;
    }

    public int reopenCount() {
        return reopenCount;
    }

    public long version() {
        return version;
    }

    public Instant detectedAt() {
        return detectedAt;
    }

    public Instant declaredAt() {
        return declaredAt;
    }

    public Instant mitigatedAt() {
        return mitigatedAt;
    }

    public Instant resolvedAt() {
        return resolvedAt;
    }

    public Instant closedAt() {
        return closedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public DeclineReason declineReason() {
        return declineReason;
    }

    public IncidentId mergedIntoId() {
        return mergedIntoId;
    }

    public UserId declaredBy() {
        return declaredBy;
    }

    public UserId reportedBy() {
        return reportedBy;
    }

    public String reportText() {
        return reportText;
    }

    public DeclarationSource declarationSource() {
        return declarationSource;
    }

    /** Applies the version the store wrote. */
    public void versionSaved(long newVersion) {
        this.version = newVersion;
    }
}
