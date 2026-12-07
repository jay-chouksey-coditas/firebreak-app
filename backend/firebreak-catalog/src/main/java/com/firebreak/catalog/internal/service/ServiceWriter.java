package com.firebreak.catalog.internal.service;

import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.TeamSummary;
import com.firebreak.catalog.api.RunbookLink;
import com.firebreak.catalog.api.RunbookLinkDraft;
import com.firebreak.catalog.api.RunbookLinkId;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.RunbookLinksChanged;
import com.firebreak.catalog.api.events.ServiceArchived;
import com.firebreak.catalog.api.events.ServiceCreated;
import com.firebreak.catalog.api.events.ServiceDependenciesChanged;
import com.firebreak.catalog.api.events.ServiceRestored;
import com.firebreak.catalog.api.events.ServiceUpdated;
import com.firebreak.catalog.internal.domain.ServiceRules;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every write of a service, with its validation, events and audit. The methods assume a running transaction and
 * that the caller has already checked rights, existence and the expected version; they collect events in an
 * {@link Outbox} for the caller to publish once everything succeeded. Shared by {@link CatalogAdminService} and the
 * import.
 */
@Component
public class ServiceWriter {

    public static final String ENTITY_TYPE = "Service";

    private final ServiceRepository repo;
    private final ServiceViews views;
    private final Directory directory;
    private final Clock clock;
    private final JsonMapper json;

    public ServiceWriter(ServiceRepository repo, ServiceViews views, Directory directory, Clock clock, JsonMapper json) {
        this.repo = repo;
        this.views = views;
        this.directory = directory;
        this.clock = clock;
        this.json = json;
    }

    // ------------------------------------------------------------------ create

    public ServiceView create(OrgId org, Actor actor, ServiceDraft draft, Set<ServiceId> dependsOn,
            List<RunbookLinkDraft> runbooks, Outbox out) {
        ServiceRules.validateDraft(draft, true);
        ServiceRules.validateRunbooks(runbooks);
        requireActiveTeam(org, draft);
        String name = ServiceRules.normalizeName(draft.name());
        if (repo.keyTaken(org, draft.key())) {
            throw ConflictException.withCode("SERVICE_KEY_TAKEN", "A service with this key already exists");
        }
        if (repo.activeNameTaken(org, ServiceRules.nameFold(name), null)) {
            throw ConflictException.withCode("SERVICE_NAME_TAKEN", "A service with this name already exists");
        }
        Instant now = Instant.now(clock);
        ServiceRow row = new ServiceRow(new ServiceId(UUID.randomUUID()), org, draft.key(), name, draft.owningTeamId(),
                draft.tier(), draft.onCallRef(), ServiceStatus.ACTIVE, false, 0, now, now);
        try {
            repo.insert(row);
        } catch (DataIntegrityViolationException e) {
            throw ConflictException.withCode("SERVICE_NAME_TAKEN", "A service with this key or name already exists");
        }
        repo.replaceRules(org, row.id(), draft.alertMatchRules());
        ServiceView created = views.view(org, row);
        out.add(new ServiceCreated(UUID.randomUUID(), org, now, actor, row.id(), row.key(), row.name(),
                row.owningTeamId(), row.tier()));
        audit(out, org, actor, row.id(), AuditEvent.Action.CREATED, null, created, now);
        ServiceView current = created;
        if (!dependsOn.isEmpty()) {
            current = setDependencies(org, actor, current, dependsOn, out);
        }
        if (!runbooks.isEmpty()) {
            current = setRunbooks(org, actor, current, runbooks, out);
        }
        return current;
    }

    // ------------------------------------------------------------------ update

    /** Applies a draft to an ACTIVE service; returns {@code before} untouched when nothing changes. */
    public ServiceView update(OrgId org, Actor actor, ServiceView before, ServiceDraft draft, Outbox out) {
        ServiceRules.validateDraft(draft, false);
        Set<String> changed = ChangeSet.diff(before, draft);
        if (changed.isEmpty()) {
            return before;
        }
        requireActiveTeam(org, draft);
        String name = ServiceRules.normalizeName(draft.name());
        if (changed.contains(ChangeSet.NAME) && repo.activeNameTaken(org, ServiceRules.nameFold(name), before.id())) {
            throw ConflictException.withCode("SERVICE_NAME_TAKEN", "A service with this name already exists");
        }
        boolean ownerMissing = before.ownerMissing();
        if (changed.contains(ChangeSet.OWNING_TEAM) && ownerMissing) {
            ownerMissing = false;
            changed.add(ChangeSet.OWNER_MISSING);
        }
        Instant now = Instant.now(clock);
        ServiceRow next = new ServiceRow(before.id(), org, before.key(), name, draft.owningTeamId(), draft.tier(),
                draft.onCallRef(), before.status(), ownerMissing, before.version() + 1, before.createdAt(), now);
        save(next, before.version());
        if (changed.contains(ChangeSet.ALERT_RULES)) {
            repo.replaceRules(org, before.id(), draft.alertMatchRules());
        }
        ServiceView after = views.view(org, next);
        out.add(new ServiceUpdated(UUID.randomUUID(), org, now, actor, before.id(), name, draft.owningTeamId(),
                draft.tier(), draft.onCallRef(), changed));
        audit(out, org, actor, before.id(), AuditEvent.Action.UPDATED, before, after, now);
        return after;
    }

    // ------------------------------------------------------------------ archive / restore

    /** Idempotent: an archived service is returned untouched. */
    public ServiceView archive(OrgId org, Actor actor, ServiceView before, Outbox out) {
        if (before.status() == ServiceStatus.ARCHIVED) {
            return before;
        }
        Instant now = Instant.now(clock);
        ServiceRow next = rowOf(before, ServiceStatus.ARCHIVED, before.version() + 1, now);
        save(next, before.version());
        ServiceView after = views.view(org, next);
        out.add(new ServiceArchived(UUID.randomUUID(), org, now, actor, before.id()));
        audit(out, org, actor, before.id(), AuditEvent.Action.UPDATED, before, after, now);
        return after;
    }

    /** Idempotent. @throws ConflictException when an ACTIVE service has taken the name meanwhile */
    public ServiceView restore(OrgId org, Actor actor, ServiceView before, Outbox out) {
        if (before.status() == ServiceStatus.ACTIVE) {
            return before;
        }
        if (repo.activeNameTaken(org, ServiceRules.nameFold(before.name()), before.id())) {
            throw ConflictException.withCode("SERVICE_NAME_TAKEN", "An active service already uses this name");
        }
        Instant now = Instant.now(clock);
        ServiceRow next = rowOf(before, ServiceStatus.ACTIVE, before.version() + 1, now);
        save(next, before.version());
        ServiceView after = views.view(org, next);
        out.add(new ServiceRestored(UUID.randomUUID(), org, now, actor, before.id()));
        audit(out, org, actor, before.id(), AuditEvent.Action.UPDATED, before, after, now);
        return after;
    }

    // ------------------------------------------------------------------ dependencies

    /**
     * Replaces the direct dependencies (full replace). Everything is validated before anything is written, so a bad
     * request leaves no partial edges. Only newly added edges must point at ACTIVE services (I4).
     */
    public ServiceView setDependencies(OrgId org, Actor actor, ServiceView before, Set<ServiceId> wanted, Outbox out) {
        Set<ServiceId> target = new LinkedHashSet<>(wanted);
        if (target.size() > ServiceRules.MAX_DEPENDENCIES) {
            throw ServiceRules.invalid("dependsOn", "at most " + ServiceRules.MAX_DEPENDENCIES + " dependencies per service");
        }
        if (target.contains(before.id())) {
            throw ServiceRules.invalid("dependsOn", "a service cannot depend on itself");
        }
        Map<ServiceId, ServiceRow> found = new HashMap<>();
        repo.findAll(org, target).forEach(r -> found.put(r.id(), r));
        List<String> problems = new ArrayList<>();
        for (ServiceId id : target) {
            ServiceRow r = found.get(id);
            if (r == null) {
                problems.add("dependsOn: unknown service " + id.value());
            } else if (!r.active() && !before.dependsOn().contains(id)) {
                problems.add("dependsOn: service " + r.key() + " is archived");
            }
        }
        if (!problems.isEmpty()) {
            throw new ValidationException("Invalid dependencies", problems);
        }
        Set<ServiceId> added = new LinkedHashSet<>(target);
        added.removeAll(before.dependsOn());
        Set<ServiceId> removed = new LinkedHashSet<>(before.dependsOn());
        removed.removeAll(target);
        if (added.isEmpty() && removed.isEmpty()) {
            return before;
        }
        Instant now = Instant.now(clock);
        ServiceRow next = rowOf(before, before.status(), before.version() + 1, now);
        save(next, before.version());
        repo.replaceDependencies(org, before.id(), target);
        ServiceView after = views.view(org, next);
        out.add(new ServiceDependenciesChanged(UUID.randomUUID(), org, now, actor, before.id(), added, removed));
        audit(out, org, actor, before.id(), AuditEvent.Action.UPDATED, before, after, now);
        return after;
    }

    // ------------------------------------------------------------------ runbooks

    /** Full replace. Ids of existing links are kept when the draft names them (or is unchanged at its position). */
    public ServiceView setRunbooks(OrgId org, Actor actor, ServiceView before, List<RunbookLinkDraft> drafts, Outbox out) {
        ServiceRules.validateRunbooks(drafts);
        Set<RunbookLinkId> existingIds = new LinkedHashSet<>();
        before.runbooks().forEach(l -> existingIds.add(l.id()));
        Set<RunbookLinkId> used = new LinkedHashSet<>();
        List<RunbookLink> links = new ArrayList<>();
        for (int i = 0; i < drafts.size(); i++) {
            RunbookLinkDraft d = drafts.get(i);
            String title = d.title().strip();
            RunbookLinkId id = null;
            if (d.id() != null && existingIds.contains(d.id()) && !used.contains(d.id())) {
                id = d.id();
            } else if (d.id() == null && i < before.runbooks().size()) {
                RunbookLink old = before.runbooks().get(i);
                if (old.title().equals(title) && old.url().equals(d.url()) && !used.contains(old.id())) {
                    id = old.id();
                }
            }
            if (id == null) {
                id = new RunbookLinkId(UUID.randomUUID());
            }
            used.add(id);
            links.add(new RunbookLink(id, title, d.url(), i, List.of()));
        }
        if (links.equals(before.runbooks())) {
            return before;
        }
        Instant now = Instant.now(clock);
        ServiceRow next = rowOf(before, before.status(), before.version() + 1, now);
        save(next, before.version());
        repo.replaceRunbooks(org, before.id(), links);
        ServiceView after = views.view(org, next);
        out.add(new RunbookLinksChanged(UUID.randomUUID(), org, now, actor, before.id(), links));
        audit(out, org, actor, before.id(), AuditEvent.Action.UPDATED, before, after, now);
        return after;
    }

    // ------------------------------------------------------------------ helpers

    private void requireActiveTeam(OrgId org, ServiceDraft draft) {
        TeamSummary team = directory.team(org, draft.owningTeamId()).orElse(null);
        if (team == null) {
            throw ServiceRules.invalid("owningTeamId", "unknown team");
        }
        if (team.archived()) {
            throw ServiceRules.invalid("owningTeamId", "the team is archived");
        }
    }

    private void save(ServiceRow next, long expectedVersion) {
        boolean ok;
        try {
            ok = repo.update(next, expectedVersion);
        } catch (DataIntegrityViolationException e) {
            throw ConflictException.withCode("SERVICE_NAME_TAKEN", "A service with this name already exists");
        }
        if (!ok) {
            throw ConflictException.withCode("VERSION_CONFLICT", "The service was changed by someone else; reload and retry");
        }
    }

    private static ServiceRow rowOf(ServiceView v, ServiceStatus status, long version, Instant now) {
        return new ServiceRow(v.id(), v.orgId(), v.key(), v.name(), v.owningTeamId(), v.tier(), v.onCallRef(), status,
                v.ownerMissing(), version, v.createdAt(), now);
    }

    private void audit(Outbox out, OrgId org, Actor actor, ServiceId id, AuditEvent.Action action, ServiceView before,
            ServiceView after, Instant now) {
        out.add(new AuditEvent(UUID.randomUUID(), org, actor, ENTITY_TYPE, id.value().toString(), action,
                before == null ? null : AuditJson.of(json, before), after == null ? null : AuditJson.of(json, after), now));
    }
}
