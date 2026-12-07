package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentTypeService;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.SaveIncidentType;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.IncidentTypesChanged;
import com.firebreak.incident.api.ConfigChange;
import com.firebreak.incident.internal.persistence.SeverityRepository;
import com.firebreak.incident.internal.persistence.TypeRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Incident types (FR-DEC-06, FR-ADM-01): any org user reads, Admins write. Archived types stay on old incidents. */
@Service
public class IncidentTypeServiceImpl implements IncidentTypeService {

    private final TypeRepository repo;
    private final SeverityRepository severities;
    private final AccessPolicy access;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;

    public IncidentTypeServiceImpl(TypeRepository repo, SeverityRepository severities, AccessPolicy access, Caller caller,
            UnitOfWork uow, AuditRecorder audit, Clock clock) {
        this.repo = repo;
        this.severities = severities;
        this.access = access;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public List<IncidentTypeView> list(boolean includeArchived) {
        access.require(caller.org(), caller.actor(), Capability.VIEW_INCIDENTS);
        return repo.list(caller.org(), includeArchived);
    }

    @Override
    public Optional<IncidentTypeView> find(IncidentTypeId id) {
        access.require(caller.org(), caller.actor(), Capability.VIEW_INCIDENTS);
        return repo.find(caller.org(), id);
    }

    @Override
    public IncidentTypeView create(SaveIncidentType c) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        String name = Check.required("name", c == null ? null : c.name(), 100);
        String description = Check.optional("description", c.description(), 2000);
        return uow.run(out -> {
            requireDefaultSeverity(org, c);
            if (repo.nameTaken(org, name, null)) {
                throw ConflictException.withCode("TYPE_NAME_TAKEN", "An incident type with this name already exists");
            }
            IncidentTypeView v = new IncidentTypeView(new IncidentTypeId(UUID.randomUUID()), name, description, c.defaultSeverityId(),
                    c.defaultVisibility() == null ? Visibility.STANDARD : c.defaultVisibility(), true);
            Instant now = clock.instant();
            repo.insert(org, v, now);
            out.add(changed(org, actor, v.id(), ConfigChange.CREATED, now));
            audit.record(out, org, actor, AuditRecorder.TYPE, v.id().value(), AuditEvent.Action.CREATED, null, json(v));
            return v;
        });
    }

    @Override
    public IncidentTypeView update(IncidentTypeId id, SaveIncidentType c) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        String name = Check.required("name", c == null ? null : c.name(), 100);
        String description = Check.optional("description", c.description(), 2000);
        return uow.run(out -> {
            IncidentTypeView before = repo.find(org, id).orElseThrow(() -> new NotFoundException("Incident type not found"));
            requireDefaultSeverity(org, c);
            if (repo.nameTaken(org, name, id)) {
                throw ConflictException.withCode("TYPE_NAME_TAKEN", "An incident type with this name already exists");
            }
            IncidentTypeView after = new IncidentTypeView(id, name, description, c.defaultSeverityId(),
                    c.defaultVisibility() == null ? Visibility.STANDARD : c.defaultVisibility(), before.active());
            if (after.equals(before)) {
                return before;
            }
            Instant now = clock.instant();
            repo.update(org, after, now);
            out.add(changed(org, actor, id, ConfigChange.UPDATED, now));
            audit.record(out, org, actor, AuditRecorder.TYPE, id.value(), AuditEvent.Action.UPDATED, json(before), json(after));
            return after;
        });
    }

    @Override
    public IncidentTypeView archive(IncidentTypeId id) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.CONFIGURE_ORG);
        return uow.run(out -> {
            IncidentTypeView before = repo.find(org, id).orElseThrow(() -> new NotFoundException("Incident type not found"));
            if (!before.active()) {
                return before;
            }
            IncidentTypeView after = new IncidentTypeView(id, before.name(), before.description(), before.defaultSeverityId(),
                    before.defaultVisibility(), false);
            Instant now = clock.instant();
            repo.update(org, after, now);
            out.add(changed(org, actor, id, ConfigChange.ARCHIVED, now));
            audit.record(out, org, actor, AuditRecorder.TYPE, id.value(), AuditEvent.Action.UPDATED, json(before), json(after));
            return after;
        });
    }

    private void requireDefaultSeverity(OrgId org, SaveIncidentType c) {
        if (c.defaultSeverityId() == null) {
            return;
        }
        SeverityView s = severities.find(org, c.defaultSeverityId()).orElse(null);
        if (s == null || !s.active()) {
            throw Check.invalid("defaultSeverityId: must be an active severity of this organisation");
        }
    }

    private IncidentTypesChanged changed(OrgId org, Actor actor, IncidentTypeId id, ConfigChange change, Instant now) {
        return new IncidentTypesChanged(UUID.randomUUID(), org, now, actor, id, change);
    }

    static Map<String, Object> json(IncidentTypeView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id().value().toString());
        m.put("name", v.name());
        m.put("description", v.description());
        m.put("defaultSeverityId", v.defaultSeverityId() == null ? null : v.defaultSeverityId().value().toString());
        m.put("defaultVisibility", v.defaultVisibility().name());
        m.put("active", v.active());
        return m;
    }
}
