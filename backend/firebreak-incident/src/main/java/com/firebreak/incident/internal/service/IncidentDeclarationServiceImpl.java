package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.Directory;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.DeclarationSource;
import com.firebreak.incident.api.DeclareIncident;
import com.firebreak.incident.api.IncidentDeclarationService;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.IncidentMemberView;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.events.IncidentDeclared;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.MemberRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Declares incidents (FR-DEC-01). Side effects (channel, paging) run in listeners of {@code IncidentDeclared}, never here. */
@Service
public class IncidentDeclarationServiceImpl implements IncidentDeclarationService {

    private final IncidentRepository incidents;
    private final MemberRepository members;
    private final References refs;
    private final IncidentViews views;
    private final AccessPolicy access;
    private final Directory directory;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;

    public IncidentDeclarationServiceImpl(IncidentRepository incidents, MemberRepository members, References refs, IncidentViews views,
            AccessPolicy access, Directory directory, Caller caller, UnitOfWork uow, AuditRecorder audit, Clock clock) {
        this.incidents = incidents;
        this.members = members;
        this.refs = refs;
        this.views = views;
        this.access = access;
        this.directory = directory;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public IncidentView declare(DeclareIncident cmd) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        access.require(org, actor, Capability.DECLARE_INCIDENT);
        if (cmd == null) {
            throw Check.invalid("body: is required");
        }
        String title = Check.required("title", cmd.title(), Check.TITLE_MAX);
        SeverityView severity = refs.activeSeverity(org, cmd.severityId());
        IncidentTypeView type = refs.activeType(org, cmd.typeId());
        Set<com.firebreak.common.ServiceId> services = refs.services(org, cmd.affectedServiceIds());
        Instant now = clock.instant();
        Check.notFuture("detectedAt", cmd.detectedAt(), now);
        String impact = Check.optional("impactSummary", cmd.impactSummary(), Check.REPORT_MAX);
        UserId declaredBy = declaredBy(org, actor, cmd.declaredBy());
        DeclarationSource source = cmd.source() == null ? DeclarationSource.WEB : cmd.source();
        if (source == DeclarationSource.ALERT_TRIAGE || source == DeclarationSource.REPORT_TRIAGE) {
            throw Check.invalid("source: triage sources are set by promotion");
        }

        return uow.run(out -> {
            Instant at = clock.instant();
            long number = incidents.nextNumber(org);
            Incident incident = Incident.declare(org, title, severity.id(), type == null ? null : type.id(), services,
                    References.visibility(cmd.visibility(), type), declaredBy, source, number, cmd.detectedAt(), at);
            incidents.insert(incident);
            members.insertIfAbsent(org, incident.id(), new IncidentMemberView(declaredBy, MemberSource.DECLARER, null, actor, at));
            out.add(new IncidentDeclared(UUID.randomUUID(), org, at, incident.id(), actor, number, title, severity.id(),
                    severity.rank(), incident.typeId(), incident.visibility(), incident.services(), declaredBy, source, List.of(),
                    impact, incident.detectedAt(), at));
            audit.record(out, org, actor, AuditRecorder.INCIDENT, incident.id().value(), AuditEvent.Action.CREATED, null,
                    AuditRecorder.of(incident));
            return views.of(incident);
        });
    }

    private UserId declaredBy(OrgId org, Actor actor, UserId requested) {
        if (requested != null) {
            if (directory.user(org, requested).isEmpty()) {
                throw Check.invalid("declaredBy: not a user of this organisation");
            }
            return requested;
        }
        if (actor instanceof Actor.UserActor u) {
            return u.userId();
        }
        throw Check.invalid("declaredBy: is required when declaring with an API key");
    }
}
