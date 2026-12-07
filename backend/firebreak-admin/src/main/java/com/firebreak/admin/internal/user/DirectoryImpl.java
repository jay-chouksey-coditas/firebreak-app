package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.admin.api.TeamSummary;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Read-only lookups for other modules. Everything is scoped to one organisation: other tenants are invisible. */
@Service
class DirectoryImpl implements Directory {

    private final UserRepository users;
    private final TeamRepository teams;

    DirectoryImpl(UserRepository users, TeamRepository teams) {
        this.users = users;
        this.teams = teams;
    }

    @Override
    public Optional<UserSummary> user(OrgId org, UserId id) {
        return users.find(org, id).map(UserRecord::toSummary);
    }

    @Override
    public List<UserSummary> users(OrgId org, Collection<UserId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return users.findMany(org, ids).stream().map(UserRecord::toSummary).toList();
    }

    @Override
    public Optional<UserSummary> findByEmail(OrgId org, String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        return users.findByEmailIn(org, email).map(UserRecord::toSummary);
    }

    @Override
    public Optional<UserSummary> findByExternalId(OrgId org, ExternalIdType type, String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return users.findByExternalId(org, type, value).map(UserRecord::toSummary);
    }

    /** Name or email contains the text. Anonymised users are left out: PIR must not match "Former user #N" (G-16). */
    @Override
    public Page<UserSummary> search(OrgId org, String text, PageRequest page) {
        UserRepository.SearchResult r = users.search(org, text, page.page() * page.size(), page.size());
        return new Page<>(r.items().stream().map(UserRecord::toSummary).toList(), page.page(), page.size(), r.total());
    }

    @Override
    public List<ContactMethod> contactMethods(OrgId org, UserId id) {
        return users.find(org, id).map(UserRecord::contactMethods).orElse(List.of());
    }

    @Override
    public Optional<TeamSummary> team(OrgId org, TeamId id) {
        return teams.find(org, id).map(TeamRecord::toSummary);
    }

    @Override
    public Optional<TeamSummary> findTeamByName(OrgId org, String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return teams.findActiveByName(org, name).map(TeamRecord::toSummary);
    }

    @Override
    public List<TeamSummary> teamsOf(OrgId org, UserId user) {
        return teams.teamsOf(org, user).stream().map(TeamRecord::toSummary).toList();
    }

    @Override
    public List<UserSummary> membersOf(OrgId org, TeamId team) {
        TeamRecord t = teams.find(org, team).orElseThrow(() -> new NotFoundException("Team not found"));
        return users.findMany(org, t.memberIds()).stream().map(UserRecord::toSummary).toList();
    }

    @Override
    public List<UserSummary> escalationContacts(OrgId org, TeamId team) {
        TeamRecord t = teams.find(org, team).orElseThrow(() -> new NotFoundException("Team not found"));
        if (t.memberIds().isEmpty()) {
            return List.of();
        }
        Map<UserId, UserRecord> byId = new HashMap<>();
        users.findMany(org, t.memberIds()).forEach(u -> byId.put(u.id(), u));
        Map<UserId, UserStatus> status = new HashMap<>();
        byId.forEach((id, u) -> status.put(id, u.status()));
        return EscalationContacts.choose(t, status).stream().map(id -> byId.get(id).toSummary()).toList();
    }
}
