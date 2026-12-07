package com.firebreak.incident.support;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.admin.api.TeamSummary;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Test double for the admin directory: teams and memberships kept in memory. Only what catalog uses is implemented. */
public final class FakeDirectory implements Directory {

    private record Key(OrgId org, TeamId team) {
    }

    private final Map<Key, TeamSummary> teams = new HashMap<>();
    private final Map<String, Set<TeamId>> memberships = new HashMap<>();
    private final Map<String, UserSummary> users = new HashMap<>();

    public void addUser(OrgId org, UserId id, com.firebreak.admin.api.OrgRole role) {
        users.put(org.value() + "/" + id.value(), new UserSummary(id, "User " + id.value().toString().substring(0, 4), "u@example.com",
                role, com.firebreak.admin.api.UserStatus.ACTIVE, com.firebreak.admin.api.UserSource.MANUAL, List.of(), null));
    }

    public TeamId addTeam(OrgId org, String name) {
        TeamId id = new TeamId(UUID.randomUUID());
        teams.put(new Key(org, id), summary(id, name, false));
        return id;
    }

    public void archiveTeam(OrgId org, TeamId id) {
        TeamSummary t = teams.get(new Key(org, id));
        teams.put(new Key(org, id), summary(id, t.name(), true));
    }

    public void addMember(OrgId org, TeamId team, UserId user) {
        memberships.computeIfAbsent(org.value() + "/" + user.value(), k -> new HashSet<>()).add(team);
    }

    public void removeMember(OrgId org, TeamId team, UserId user) {
        memberships.getOrDefault(org.value() + "/" + user.value(), new HashSet<>()).remove(team);
    }

    private static TeamSummary summary(TeamId id, String name, boolean archived) {
        return new TeamSummary(id, name, List.of(), List.of(), List.of(), null, archived);
    }

    @Override
    public Optional<TeamSummary> team(OrgId org, TeamId id) {
        return Optional.ofNullable(teams.get(new Key(org, id)));
    }

    @Override
    public Optional<TeamSummary> findTeamByName(OrgId org, String name) {
        return teams.entrySet().stream().filter(e -> e.getKey().org().equals(org) && !e.getValue().archived()
                && e.getValue().name().toLowerCase(Locale.ROOT).equals(name.strip().toLowerCase(Locale.ROOT)))
                .map(Map.Entry::getValue).findFirst();
    }

    @Override
    public List<TeamSummary> teamsOf(OrgId org, UserId user) {
        List<TeamSummary> out = new ArrayList<>();
        for (TeamId t : memberships.getOrDefault(org.value() + "/" + user.value(), Set.of())) {
            TeamSummary s = teams.get(new Key(org, t));
            if (s != null && !s.archived()) {
                out.add(s);
            }
        }
        return out;
    }

    @Override
    public Optional<UserSummary> user(OrgId org, UserId id) {
        return Optional.ofNullable(users.get(org.value() + "/" + id.value()));
    }

    @Override
    public List<UserSummary> users(OrgId org, Collection<UserId> ids) {
        return List.of();
    }

    @Override
    public Optional<UserSummary> findByEmail(OrgId org, String email) {
        return Optional.empty();
    }

    @Override
    public Optional<UserSummary> findByExternalId(OrgId org, ExternalIdType type, String value) {
        return Optional.empty();
    }

    @Override
    public Page<UserSummary> search(OrgId org, String text, PageRequest page) {
        return new Page<>(List.of(), page.page(), page.size(), 0);
    }

    @Override
    public List<ContactMethod> contactMethods(OrgId org, UserId id) {
        return List.of();
    }

    @Override
    public List<UserSummary> membersOf(OrgId org, TeamId team) {
        return List.of();
    }

    @Override
    public List<UserSummary> escalationContacts(OrgId org, TeamId team) {
        return List.of();
    }
}
