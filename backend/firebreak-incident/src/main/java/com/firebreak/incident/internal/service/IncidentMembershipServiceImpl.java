package com.firebreak.incident.internal.service;

import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.IncidentMemberView;
import com.firebreak.incident.api.IncidentMembershipService;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.IncidentMemberAdded;
import com.firebreak.incident.api.events.IncidentMemberRemoved;
import com.firebreak.incident.internal.domain.Incident;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.MemberRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Members of an incident (FR-DEC-07, FR-ADM-06) and the break-glass join (decision B6). Calls from modules that run
 * outside a request (people reacting to an event) act as the system within the incident own organisation.
 */
@Service
public class IncidentMembershipServiceImpl implements IncidentMembershipService {

    static final int REASON_MIN = 10;
    static final int REASON_MAX = 500;

    private final IncidentRepository incidents;
    private final MemberRepository members;
    private final IncidentGate gate;
    private final IncidentAccessImpl access;
    private final Directory directory;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;

    public IncidentMembershipServiceImpl(IncidentRepository incidents, MemberRepository members, IncidentGate gate,
            IncidentAccessImpl access, Directory directory, Caller caller, UnitOfWork uow, AuditRecorder audit, Clock clock) {
        this.incidents = incidents;
        this.members = members;
        this.gate = gate;
        this.access = access;
        this.directory = directory;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    /** Organisation, actor and incident of a membership change. */
    private record Scope(OrgId org, Actor actor, Incident incident) {
    }

    private Scope scope(IncidentId id) {
        if (caller.present()) {
            return new Scope(caller.org(), caller.actor(), gate.editable(id));
        }
        OrgId org = incidents.header(id).map(IncidentRepository.Header::orgId).orElseThrow(IncidentAccessImpl::notFound);
        Incident incident = incidents.find(org, id).orElseThrow(IncidentAccessImpl::notFound);
        return new Scope(org, new Actor.SystemActor("incident"), incident);
    }

    @Override
    public void addMember(IncidentId id, UserId user, MemberSource source) {
        if (source == null || source == MemberSource.BREAK_GLASS) {
            throw Check.invalid("source: break-glass joins use their own endpoint");
        }
        Scope s = scope(id);
        uow.run(out -> {
            if (directory.user(s.org(), user).isEmpty()) {
                throw Check.invalid("userId: not a user of this organisation");
            }
            Instant now = clock.instant();
            var existing = members.sourceOf(id, user);
            if (existing.isPresent()) {
                MemberSource old = existing.get();
                if (source == MemberSource.PAGED && (old == MemberSource.INVITED || old == MemberSource.ROLE_ASSIGNED)) {
                    members.setSource(id, user, MemberSource.PAGED);
                    audit.record(out, s.org(), s.actor(), AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED,
                            memberJson(user, old, null), memberJson(user, MemberSource.PAGED, null));
                }
                return null;
            }
            IncidentMemberView row = new IncidentMemberView(user, source, null, s.actor(), now);
            if (members.insertIfAbsent(s.org(), id, row)) {
                out.add(new IncidentMemberAdded(UUID.randomUUID(), s.org(), now, id, s.actor(), user, source, null));
                audit.record(out, s.org(), s.actor(), AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, null,
                        memberJson(user, source, null));
            }
            return null;
        });
    }

    @Override
    public void removeMember(IncidentId id, UserId user) {
        Scope s = scope(id);
        uow.run(out -> {
            MemberSource source = members.sourceOf(id, user).orElseThrow(() -> new NotFoundException("Member not found"));
            if (s.incident().visibility() == Visibility.RESTRICTED && members.count(id) <= 1) {
                throw ConflictException.withCode("LAST_MEMBER", "A restricted incident must keep at least one member");
            }
            if (members.delete(id, user)) {
                Instant now = clock.instant();
                out.add(new IncidentMemberRemoved(UUID.randomUUID(), s.org(), now, id, s.actor(), user, source));
                audit.record(out, s.org(), s.actor(), AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED,
                        memberJson(user, source, null), null);
            }
            return null;
        });
    }

    @Override
    public List<IncidentMemberView> members(IncidentId id) {
        gate.viewable(id);
        return members.list(id);
    }

    @Override
    public IncidentMemberView breakGlassJoin(long number, String reason) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        // Every condition that would reveal or deny a restricted incident is the same 404, checked before the reason.
        if (!(actor instanceof Actor.UserActor u) || access.role(org, u.userId()) != OrgRole.ADMIN) {
            throw IncidentAccessImpl.notFound();
        }
        Incident incident = incidents.findByNumber(org, number).filter(i -> i.visibility() == Visibility.RESTRICTED)
                .orElseThrow(IncidentAccessImpl::notFound);
        String why = reason == null ? "" : reason.trim();
        if (why.codePointCount(0, why.length()) < REASON_MIN || why.codePointCount(0, why.length()) > REASON_MAX) {
            throw Check.invalid("reason: must be " + REASON_MIN + " to " + REASON_MAX + " characters");
        }
        IncidentId id = incident.id();
        return uow.run(out -> {
            var existing = members.find(id, u.userId());
            if (existing.isPresent()) {
                return existing.get();
            }
            Instant now = clock.instant();
            IncidentMemberView row = new IncidentMemberView(u.userId(), MemberSource.BREAK_GLASS, why, actor, now);
            if (members.insertIfAbsent(org, id, row)) {
                out.add(new IncidentMemberAdded(UUID.randomUUID(), org, now, id, actor, u.userId(), MemberSource.BREAK_GLASS, why));
                audit.record(out, org, actor, AuditRecorder.INCIDENT, id.value(), AuditEvent.Action.UPDATED, null,
                        memberJson(u.userId(), MemberSource.BREAK_GLASS, why));
            }
            return members.find(id, u.userId()).orElseThrow();
        });
    }

    private static Map<String, Object> memberJson(UserId user, MemberSource source, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("memberUserId", user.value().toString());
        m.put("source", source.name());
        if (reason != null) {
            m.put("reason", reason);
        }
        return m;
    }
}
