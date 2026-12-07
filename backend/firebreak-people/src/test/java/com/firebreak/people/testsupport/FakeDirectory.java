package com.firebreak.people.testsupport;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.internal.port.DirectoryPort;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory admin directory with the escalation-contact fallback of decision D1. */
public class FakeDirectory implements DirectoryPort {

    public record Team(OrgId org, List<UserId> members, List<UserId> leads, List<UserId> contacts, OnCallRef onCall) {
    }

    private final Map<UserId, UserRef> users = new ConcurrentHashMap<>();
    private final Map<UserId, OrgId> userOrg = new ConcurrentHashMap<>();
    private final Map<UserId, List<ContactMethod>> contacts = new ConcurrentHashMap<>();
    private final Map<TeamId, Team> teams = new LinkedHashMap<>();
    private final FakeOrgAccess access;

    public FakeDirectory(FakeOrgAccess access) {
        this.access = access;
    }

    public UserRef addUser(OrgId org, UserId id, String name, String email, OrgRole role, boolean active) {
        UserRef ref = new UserRef(id, name, email, active, role);
        users.put(id, ref);
        userOrg.put(id, org);
        access.role(id, role);
        return ref;
    }

    public void contactMethods(UserId id, ContactMethod... methods) {
        contacts.put(id, List.of(methods));
    }

    public void team(TeamId id, OrgId org, List<UserId> members, List<UserId> leads, List<UserId> escalation, OnCallRef onCall) {
        teams.put(id, new Team(org, members, leads, escalation, onCall));
    }

    @Override
    public Optional<UserRef> user(OrgId org, UserId id) {
        return Optional.ofNullable(users.get(id)).filter(u -> org.equals(userOrg.get(id)));
    }

    @Override
    public Optional<UserRef> userByEmail(OrgId org, String email) {
        if (email == null) {
            return Optional.empty();
        }
        return users.values().stream().filter(u -> org.equals(userOrg.get(u.id())) && u.email() != null && u.email().equalsIgnoreCase(email.trim()))
                .findFirst();
    }

    @Override
    public List<ContactMethod> contactMethods(OrgId org, UserId id) {
        return contacts.getOrDefault(id, List.of());
    }

    @Override
    public List<UserRef> escalationContacts(OrgId org, TeamId team) {
        Team t = teams.get(team);
        if (t == null || !t.org().equals(org)) {
            return List.of();
        }
        List<UserId> ids = !t.contacts().isEmpty() ? t.contacts() : !t.leads().isEmpty() ? t.leads() : t.members();
        List<UserRef> out = new ArrayList<>();
        for (UserId id : ids) {
            UserRef u = users.get(id);
            if (u != null && u.active()) {
                out.add(u);
            }
        }
        return out;
    }

    @Override
    public Optional<OnCallRef> teamOnCallRef(OrgId org, TeamId team) {
        Team t = teams.get(team);
        return t == null || !t.org().equals(org) ? Optional.empty() : Optional.ofNullable(t.onCall());
    }

    @Override
    public boolean teamExists(OrgId org, TeamId team) {
        Team t = teams.get(team);
        return t != null && t.org().equals(org);
    }
}
