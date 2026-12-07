package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.events.TeamArchived;
import com.firebreak.admin.api.events.TeamCreated;
import com.firebreak.admin.api.events.TeamMembershipChanged;
import com.firebreak.admin.api.events.TeamUpdated;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Teams: create, update, replace members, archive. Teams are never deleted (catalog ownership points at them).
 * All changes of one organisation run under its row lock.
 */
@Service
public class TeamService {

    public static final String TEAM_NAME_TAKEN = "TEAM_NAME_TAKEN";
    public static final String TEAM_ARCHIVED = "TEAM_ARCHIVED";
    /** Not specified in the docs (gap G-05): chosen here. */
    public static final int MAX_NAME_LENGTH = 100;
    public static final int MAX_MEMBERS = 10_000;

    /**
     * A change to a team; a null field is left as is. {@code clearOnCallScheduleRef} removes the reference (a null
     * reference alone means "unchanged").
     */
    public record TeamUpdate(String name, OnCallScheduleRef onCallScheduleRef, boolean clearOnCallScheduleRef,
            List<UserId> leadIds, List<UserId> escalationContactIds) {

        public static TeamUpdate rename(String name) {
            return new TeamUpdate(name, null, false, null, null);
        }
    }

    private final TeamRepository teams;
    private final UserRepository users;
    private final OrgService orgs;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;

    TeamService(TeamRepository teams, UserRepository users, OrgService orgs, TransactionOperations tx,
            ApplicationEventPublisher events, Clock clock, JsonMapper json) {
        this.teams = teams;
        this.users = users;
        this.orgs = orgs;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
    }

    /** A new team has no members, so it cannot have leads or escalation contacts yet. */
    public TeamRecord create(OrgId org, Actor actor, String rawName, OnCallScheduleRef ref, List<UserId> leadIds) {
        String name = validName(rawName);
        if (leadIds != null && !leadIds.isEmpty()) {
            throw new ValidationException("Invalid team", List.of("leads must be members; add members first"));
        }
        return tx.execute(status -> {
            orgs.lock(org);
            Instant now = Instant.now(clock);
            TeamRecord t = new TeamRecord(new TeamId(UUID.randomUUID()), org, name, ref, false, now, List.of(), List.of(), List.of());
            insert(t);
            events.publishEvent(new TeamCreated(UUID.randomUUID(), org, now, t.id(), name, ref));
            audit(org, actor, t.id(), AuditEvent.Action.CREATED, null, t, now);
            return t;
        });
    }

    public TeamRecord update(OrgId org, Actor actor, TeamId id, TeamUpdate change) {
        String newName = change.name() == null ? null : validName(change.name());
        return tx.execute(status -> {
            orgs.lock(org);
            TeamRecord before = loadWritable(org, id);
            String name = newName != null ? newName : before.name();
            OnCallScheduleRef ref = change.clearOnCallScheduleRef() ? null
                    : change.onCallScheduleRef() != null ? change.onCallScheduleRef() : before.onCallScheduleRef();
            List<UserId> leads = change.leadIds() != null ? distinct(change.leadIds()) : before.leadIds();
            List<UserId> contacts = change.escalationContactIds() != null ? distinct(change.escalationContactIds())
                    : before.escalationContactIds();
            requireMembers(before, leads, "leadIds");
            requireMembers(before, contacts, "escalationContactIds");

            boolean detailsChanged = !name.equals(before.name()) || !java.util.Objects.equals(ref, before.onCallScheduleRef());
            boolean rolesChanged = !Set.copyOf(leads).equals(Set.copyOf(before.leadIds()))
                    || !Set.copyOf(contacts).equals(Set.copyOf(before.escalationContactIds()));
            if (!detailsChanged && !rolesChanged) {
                return before;
            }
            if (detailsChanged) {
                try {
                    teams.updateDetails(id, name, ref);
                } catch (DuplicateKeyException e) {
                    throw nameTaken();
                }
            }
            if (rolesChanged) {
                teams.replaceMembers(id, memberRows(before.memberIds(), leads, contacts));
            }
            TeamRecord after = teams.find(org, id).orElseThrow();
            Instant now = Instant.now(clock);
            events.publishEvent(new TeamUpdated(UUID.randomUUID(), org, now, id, after.name(), after.onCallScheduleRef()));
            audit(org, actor, id, AuditEvent.Action.UPDATED, before, after, now);
            return after;
        });
    }

    /**
     * Replaces the member list. Leads and escalation contacts who are no longer members are dropped from those
     * roles, and a removed member's primary team is cleared if it was this team.
     */
    public TeamRecord setMembers(OrgId org, Actor actor, TeamId id, List<UserId> requested) {
        List<UserId> wanted = distinct(requested);
        if (wanted.size() > MAX_MEMBERS) {
            throw new ValidationException("Invalid team", List.of("a team has at most " + MAX_MEMBERS + " members"));
        }
        return tx.execute(status -> {
            orgs.lock(org);
            TeamRecord before = loadWritable(org, id);
            if (!wanted.isEmpty() && users.findMany(org, wanted).size() != wanted.size()) {
                throw new ValidationException("Invalid team", List.of("every member must be a user of this organisation"));
            }
            Set<UserId> old = new LinkedHashSet<>(before.memberIds());
            Set<UserId> now = new LinkedHashSet<>(wanted);
            Set<UserId> added = new LinkedHashSet<>(now);
            added.removeAll(old);
            Set<UserId> removed = new LinkedHashSet<>(old);
            removed.removeAll(now);
            if (added.isEmpty() && removed.isEmpty()) {
                return before;
            }
            List<UserId> leads = before.leadIds().stream().filter(now::contains).toList();
            List<UserId> contacts = before.escalationContactIds().stream().filter(now::contains).toList();
            teams.replaceMembers(id, memberRows(wanted, leads, contacts));
            teams.clearPrimaryTeamForRemoved(id, removed);
            TeamRecord after = teams.find(org, id).orElseThrow();
            Instant at = Instant.now(clock);
            events.publishEvent(new TeamMembershipChanged(UUID.randomUUID(), org, at, id, added, removed));
            audit(org, actor, id, AuditEvent.Action.UPDATED, before, after, at);
            return after;
        });
    }

    /** Idempotent: archiving an archived team changes nothing and publishes nothing. */
    public TeamRecord archive(OrgId org, Actor actor, TeamId id) {
        return tx.execute(status -> {
            orgs.lock(org);
            TeamRecord before = load(org, id);
            if (before.archived()) {
                return before;
            }
            teams.archive(id);
            TeamRecord after = teams.find(org, id).orElseThrow();
            Instant now = Instant.now(clock);
            events.publishEvent(new TeamArchived(UUID.randomUUID(), org, now, id));
            audit(org, actor, id, AuditEvent.Action.UPDATED, before, after, now);
            return after;
        });
    }

    public TeamRecord get(OrgId org, TeamId id) {
        return load(org, id);
    }

    public List<TeamRecord> list(OrgId org, boolean includeArchived) {
        return teams.list(org, includeArchived);
    }

    // ------------------------------------------------------------------ helpers

    private TeamRecord load(OrgId org, TeamId id) {
        return teams.find(org, id).orElseThrow(() -> new NotFoundException("Team not found"));
    }

    private TeamRecord loadWritable(OrgId org, TeamId id) {
        TeamRecord t = load(org, id);
        if (t.archived()) {
            throw ConflictException.withCode(TEAM_ARCHIVED, "An archived team cannot be changed.");
        }
        return t;
    }

    private void insert(TeamRecord t) {
        try {
            teams.insert(t);
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
    }

    private static ConflictException nameTaken() {
        return ConflictException.withCode(TEAM_NAME_TAKEN, "A team with this name already exists.");
    }

    private static void requireMembers(TeamRecord team, List<UserId> ids, String field) {
        Set<UserId> members = Set.copyOf(team.memberIds());
        for (UserId id : ids) {
            if (!members.contains(id)) {
                throw new ValidationException("Invalid team", List.of(field + " must be members of the team"));
            }
        }
    }

    private static List<UserId> distinct(List<UserId> ids) {
        return new ArrayList<>(new LinkedHashSet<>(ids));
    }

    private static List<TeamRepository.Member> memberRows(List<UserId> members, List<UserId> leads, List<UserId> contacts) {
        Set<UserId> l = Set.copyOf(leads);
        Set<UserId> c = Set.copyOf(contacts);
        return members.stream().map(u -> new TeamRepository.Member(u, l.contains(u), c.contains(u))).toList();
    }

    static String validName(String raw) {
        String name = raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
        if (name.isEmpty()) {
            throw new ValidationException("Invalid team", List.of("name must not be blank"));
        }
        if (name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            throw new ValidationException("Invalid team", List.of("name must be at most " + MAX_NAME_LENGTH + " characters"));
        }
        return name;
    }

    private void audit(OrgId org, Actor actor, TeamId id, AuditEvent.Action action, TeamRecord before, TeamRecord after,
            Instant now) {
        events.publishEvent(new AuditEvent(UUID.randomUUID(), org, actor, "Team", id.value().toString(), action,
                before == null ? null : snapshot(before), snapshot(after), now));
    }

    private String snapshot(TeamRecord t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", t.name());
        m.put("archived", t.archived());
        m.put("onCallProvider", t.onCallScheduleRef() == null ? null : t.onCallScheduleRef().provider().name());
        m.put("onCallScheduleId", t.onCallScheduleRef() == null ? null : t.onCallScheduleRef().externalScheduleId());
        m.put("memberIds", t.memberIds().stream().map(u -> u.value().toString()).toList());
        m.put("leadIds", t.leadIds().stream().map(u -> u.value().toString()).toList());
        m.put("escalationContactIds", t.escalationContactIds().stream().map(u -> u.value().toString()).toList());
        return json.writeValueAsString(m);
    }
}
