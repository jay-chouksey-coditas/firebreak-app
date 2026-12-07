package com.firebreak.people.testsupport;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.RequestContext;
import com.firebreak.common.UserId;
import com.firebreak.people.internal.port.IncidentPort;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-memory incident access and facts, following IncidentAccess rules: restricted incidents need membership. */
public class FakeIncidents implements IncidentPort {

    public record MemberCall(IncidentId incident, UserId user, MemberReason reason) {
    }

    private final Map<IncidentId, IncidentInfo> infos = new ConcurrentHashMap<>();
    private final Map<IncidentId, Set<UserId>> members = new ConcurrentHashMap<>();
    private final Map<IncidentId, Set<UserId>> paged = new ConcurrentHashMap<>();
    public final List<MemberCall> memberCalls = new CopyOnWriteArrayList<>();
    private final FakeDirectory directory;
    private final FakeOrgAccess access;
    private final RequestContext ctx;

    public FakeIncidents(FakeDirectory directory, FakeOrgAccess access, RequestContext ctx) {
        this.directory = directory;
        this.access = access;
        this.ctx = ctx;
    }

    public void add(IncidentInfo info, UserId... initialMembers) {
        infos.put(info.id(), info);
        members.put(info.id(), java.util.Collections.synchronizedSet(new HashSet<>(List.of(initialMembers))));
        paged.put(info.id(), java.util.Collections.synchronizedSet(new HashSet<>()));
    }

    public void end(IncidentId id) {
        IncidentInfo i = infos.get(id);
        infos.put(id, new IncidentInfo(i.id(), i.orgId(), i.number(), i.title(), i.severity(), i.restricted(), true, i.services()));
    }

    public Set<UserId> membersOf(IncidentId id) {
        return members.getOrDefault(id, Set.of());
    }

    @Override
    public Optional<IncidentInfo> incident(IncidentId id) {
        IncidentInfo i = infos.get(id);
        if (i == null || !i.orgId().equals(ctx.orgId()) || !visible(i, ctx.actor())) {
            return Optional.empty();
        }
        return Optional.of(i);
    }

    private boolean visible(IncidentInfo i, Actor actor) {
        if (!(actor instanceof Actor.UserActor u)) {
            return true;
        }
        return canView(i.id(), u.userId());
    }

    @Override
    public boolean canView(IncidentId id, UserId user) {
        IncidentInfo i = infos.get(id);
        if (i == null || directory.user(i.orgId(), user).isEmpty()) {
            return false;
        }
        return !i.restricted() || members.get(id).contains(user);
    }

    @Override
    public boolean canEdit(IncidentId id, UserId user) {
        if (!canView(id, user)) {
            return false;
        }
        OrgRole role = access.roleOf(infos.get(id).orgId(), user);
        return role != OrgRole.VIEWER || paged.get(id).contains(user);
    }

    @Override
    public void requireView(IncidentId id) {
        IncidentInfo i = infos.get(id);
        boolean ok = i != null && i.orgId().equals(ctx.orgId()) && visible(i, ctx.actor());
        if (!ok) {
            throw new NotFoundException("Incident not found");
        }
    }

    @Override
    public void requireEdit(IncidentId id) {
        requireView(id);
        if (ctx.actor() instanceof Actor.UserActor u && !canEdit(id, u.userId())) {
            throw new ForbiddenException("You do not have permission to change this incident");
        }
    }

    @Override
    public void addMember(IncidentId id, UserId user, MemberReason reason) {
        memberCalls.add(new MemberCall(id, user, reason));
        members.computeIfAbsent(id, k -> java.util.Collections.synchronizedSet(new HashSet<>())).add(user);
        if (reason == MemberReason.PAGED) {
            paged.computeIfAbsent(id, k -> java.util.Collections.synchronizedSet(new HashSet<>())).add(user);
        }
    }
}
