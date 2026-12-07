package com.firebreak.people.internal.assignment;

import com.firebreak.admin.api.Capability;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.RoleAssignmentId;
import com.firebreak.people.api.RoleAssignmentKind;
import com.firebreak.people.api.RoleAssignmentService;
import com.firebreak.people.api.RoleAssignmentView;
import com.firebreak.people.api.RoleDefinition;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.api.RoleEndReason;
import com.firebreak.people.api.events.RoleAssigned;
import com.firebreak.people.api.events.RoleHandedOver;
import com.firebreak.people.api.events.RoleUnassigned;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.Locks;
import com.firebreak.people.internal.Outbox;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.participant.ParticipantServiceImpl;
import com.firebreak.people.internal.port.DirectoryPort;
import com.firebreak.people.internal.port.IncidentPort;
import com.firebreak.people.internal.port.OrgAccessPort;
import com.firebreak.people.internal.role.BuiltInRoles;
import com.firebreak.people.internal.role.RoleDefinitionServiceImpl;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Role assignment, reassignment, handover and unassignment (FR-PPL-02). Every change of one incident runs under a striped lock
 * keyed by the incident and validates before it writes; the unique active key of the table is the backstop. Assignments are
 * never deleted: the history is the list of ended rows.
 */
@Service
public class RoleAssignmentServiceImpl implements RoleAssignmentService {

    public static final int NOTE_MAX = 2000;

    private final RoleAssignmentRepository assignments;
    private final RoleDefinitionServiceImpl roles;
    private final ParticipantServiceImpl participants;
    private final IncidentPort incidents;
    private final DirectoryPort directory;
    private final OrgAccessPort access;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Clock clock;
    private final Locks locks = new Locks(128);

    public RoleAssignmentServiceImpl(RoleAssignmentRepository assignments, RoleDefinitionServiceImpl roles, ParticipantServiceImpl participants,
            IncidentPort incidents, DirectoryPort directory, OrgAccessPort access, Caller caller, UnitOfWork uow, AuditRecorder audit, Clock clock) {
        this.assignments = assignments;
        this.roles = roles;
        this.participants = participants;
        this.incidents = incidents;
        this.directory = directory;
        this.access = access;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public List<RoleAssignmentView> current(IncidentId incident) {
        OrgId org = caller.org();
        incidents.requireView(incident);
        List<RoleAssignmentView> active = assignments.active(incident);
        return roles.activeRoles(org).stream().map(r -> active.stream().filter(a -> a.roleId().equals(r.id())).findFirst()
                .orElseGet(() -> new RoleAssignmentView(null, incident, r.id(), r.key(), r.name(), null, null, null, null, null, null, null, null)))
                .toList();
    }

    @Override
    public List<RoleAssignmentView> history(IncidentId incident) {
        incidents.requireView(incident);
        return assignments.history(incident);
    }

    @Override
    public Optional<UserId> holderOf(IncidentId incident, String roleKey) {
        return assignments.holderOf(incident, roleKey);
    }

    private IncidentPort.IncidentInfo openIncident(IncidentId incident) {
        IncidentPort.IncidentInfo info = incidents.incident(incident).orElseThrow(() -> new NotFoundException("Incident not found"));
        if (info.ended()) {
            throw new ConflictException("The incident has ended");
        }
        return info;
    }

    private static String checkNote(String note, boolean required) {
        String n = note == null ? null : note.strip();
        if (required && (n == null || n.isEmpty())) {
            throw new ValidationException("Request is invalid", List.of("note: is required"));
        }
        if (n != null && n.length() > NOTE_MAX) {
            throw new ValidationException("Request is invalid", List.of("note: must be at most " + NOTE_MAX + " characters"));
        }
        return n == null || n.isEmpty() ? null : n;
    }

    private RoleDefinition activeRole(OrgId org, RoleDefinitionId id) {
        RoleDefinition role = roles.require(org, id);
        if (role.archived()) {
            throw new ValidationException("Request is invalid", List.of("roleId: the role is archived"));
        }
        return role;
    }

    private void requireUser(OrgId org, UserId user) {
        var u = directory.user(org, user).orElseThrow(() -> new ValidationException("Request is invalid", List.of("userId: not a user of this organisation")));
        if (!u.active()) {
            throw new ValidationException("Request is invalid", List.of("userId: the user is deactivated"));
        }
    }

    @Override
    public RoleAssignmentView assign(IncidentId incident, RoleDefinitionId role, UserId user, String note) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        incidents.requireEdit(incident);
        String n = checkNote(note, false);
        openIncident(incident);
        RoleDefinition def = activeRole(org, role);
        requireUser(org, user);
        return locks.with(incident, () -> uow.run(out -> {
            Optional<RoleAssignmentView> holder = assignments.active(incident, role);
            if (holder.isPresent() && holder.get().userId().equals(user)) {
                return holder.get();
            }
            RoleAssignmentKind kind = holder.isPresent() ? RoleAssignmentKind.REASSIGNED : RoleAssignmentKind.ASSIGNED;
            RoleAssignmentView row = replace(out, org, incident, def, holder.orElse(null), user, kind, n, actor, RoleEndReason.REPLACED);
            out.add(new RoleAssigned(UUID.randomUUID(), org, row.assignedAt(), incident, actor, role, def.key(), user,
                    holder.map(RoleAssignmentView::userId).orElse(null), kind, n));
            return row;
        }));
    }

    @Override
    public RoleAssignmentView handOver(IncidentId incident, RoleDefinitionId role, UserId to, String note) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        incidents.requireEdit(incident);
        String n = checkNote(note, true);
        openIncident(incident);
        RoleDefinition def = activeRole(org, role);
        requireUser(org, to);
        return locks.with(incident, () -> uow.run(out -> {
            RoleAssignmentView holder = assignments.active(incident, role)
                    .orElseThrow(() -> new ConflictException("The role has no holder to hand over from"));
            if (holder.userId().equals(to)) {
                throw new ValidationException("Request is invalid", List.of("toUserId: the role is already held by this user"));
            }
            requireMayHandOver(org, incident, holder, actor);
            RoleAssignmentView row = replace(out, org, incident, def, holder, to, RoleAssignmentKind.HANDOVER, n, actor, RoleEndReason.REPLACED);
            out.add(new RoleHandedOver(UUID.randomUUID(), org, row.assignedAt(), incident, actor, role, def.key(), holder.userId(), to, n, null));
            return row;
        }));
    }

    /** The holder, the IC or an org Admin may hand a role over; non-user actors (integrations) act with the rights of their caller. */
    private void requireMayHandOver(OrgId org, IncidentId incident, RoleAssignmentView holder, Actor actor) {
        if (!(actor instanceof Actor.UserActor u)) {
            return;
        }
        boolean isHolder = holder.userId().equals(u.userId());
        boolean isIc = assignments.holderOf(incident, BuiltInRoles.IC).map(ic -> ic.equals(u.userId())).orElse(false);
        if (!isHolder && !isIc && !access.can(org, actor, Capability.CONFIGURE_ORG)) {
            throw new ForbiddenException("Only the role holder, the Incident Commander or an Admin can hand this role over");
        }
    }

    @Override
    public void unassign(IncidentId incident, RoleDefinitionId role) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        incidents.requireEdit(incident);
        IncidentPort.IncidentInfo info = incidents.incident(incident).orElseThrow(() -> new NotFoundException("Incident not found"));
        RoleDefinition def = roles.require(org, role);
        locks.run(incident, () -> uow.run(out -> {
            Optional<RoleAssignmentView> holder = assignments.active(incident, role);
            if (holder.isEmpty()) {
                return null;
            }
            if (def.key().equals(BuiltInRoles.IC) && !info.ended()) {
                throw new ConflictException("The Incident Commander cannot be unassigned while the incident is open; hand the role over instead");
            }
            Instant now = clock.instant();
            assignments.end(holder.get().id(), now, RoleEndReason.UNASSIGNED);
            out.add(new RoleUnassigned(UUID.randomUUID(), org, now, incident, actor, role, def.key(), holder.get().userId()));
            audit.record(out, org, actor, AuditRecorder.ROLE_ASSIGNMENT, holder.get().id().value(), AuditEvent.Action.UPDATED,
                    json(holder.get()), json(ended(holder.get(), now, RoleEndReason.UNASSIGNED)));
            return null;
        }));
    }

    /**
     * Makes the declarer the IC (kind DEFAULT_DECLARER) unless the role was ever assigned; redelivered declarations therefore
     * never reset an IC that was reassigned in the meantime.
     *
     * @return true when the IC was set now
     */
    public boolean assignDefaultIc(OrgId org, IncidentId incident, UserId user, Actor actor) {
        RoleDefinition ic = roles.requireKey(org, BuiltInRoles.IC);
        return locks.with(incident, () -> uow.run(out -> {
            if (assignments.everAssigned(incident, ic.id())) {
                return false;
            }
            RoleAssignmentView row = replace(out, org, incident, ic, null, user, RoleAssignmentKind.DEFAULT_DECLARER, null, actor, RoleEndReason.REPLACED);
            out.add(new RoleAssigned(UUID.randomUUID(), org, row.assignedAt(), incident, actor, ic.id(), ic.key(), user, null,
                    RoleAssignmentKind.DEFAULT_DECLARER, null));
            return true;
        }));
    }

    /** Ends the previous holder, inserts the new row, makes the new holder a participant and member, and audits. */
    private RoleAssignmentView replace(Outbox out, OrgId org, IncidentId incident, RoleDefinition def, RoleAssignmentView previous, UserId user,
            RoleAssignmentKind kind, String note, Actor actor, RoleEndReason endReason) {
        Instant now = clock.instant();
        if (previous != null) {
            assignments.end(previous.id(), now, endReason);
        }
        RoleAssignmentView row = new RoleAssignmentView(new RoleAssignmentId(UUID.randomUUID()), incident, def.id(), def.key(), def.name(), user,
                kind, now, actor, null, null, note, null);
        if (!assignments.insert(org, row)) {
            throw new ConflictException("The role was just taken by someone else; reload and try again");
        }
        participants.join(org, incident, user, kind == RoleAssignmentKind.DEFAULT_DECLARER ? JoinSource.DECLARER : JoinSource.ROLE, actor);
        if (kind != RoleAssignmentKind.DEFAULT_DECLARER) {
            incidents.addMember(incident, user, IncidentPort.MemberReason.ROLE_ASSIGNED);
        }
        audit.record(out, org, actor, AuditRecorder.ROLE_ASSIGNMENT, row.id().value(),
                previous == null ? AuditEvent.Action.CREATED : AuditEvent.Action.UPDATED, previous == null ? null : json(previous), json(row));
        return row;
    }

    private static RoleAssignmentView ended(RoleAssignmentView v, Instant at, RoleEndReason reason) {
        return new RoleAssignmentView(v.id(), v.incidentId(), v.roleId(), v.roleKey(), v.roleName(), v.userId(), v.kind(), v.assignedAt(), v.assignedBy(),
                at, reason, v.handoverNote(), v.shiftHandoverId());
    }

    static Map<String, Object> json(RoleAssignmentView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.id().value().toString());
        m.put("incidentId", v.incidentId().value().toString());
        m.put("roleKey", v.roleKey());
        m.put("userId", v.userId().value().toString());
        m.put("kind", v.kind().name());
        m.put("handoverNote", v.handoverNote());
        m.put("endedAt", v.endedAt() == null ? null : v.endedAt().toString());
        m.put("endedReason", v.endedReason() == null ? null : v.endedReason().name());
        return m;
    }
}
