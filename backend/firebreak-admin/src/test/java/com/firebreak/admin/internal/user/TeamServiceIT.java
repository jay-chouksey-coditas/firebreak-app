package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.OnCallProvider;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.events.TeamArchived;
import com.firebreak.admin.api.events.TeamCreated;
import com.firebreak.admin.api.events.TeamMembershipChanged;
import com.firebreak.admin.api.events.TeamUpdated;
import com.firebreak.admin.api.events.UserUpdated;
import com.firebreak.admin.internal.user.TeamService.TeamUpdate;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class TeamServiceIT extends UserTestBase {

    private OrgId org() {
        return free(1, 0, 0);
    }

    private List<UserId> members(OrgId org, int n) {
        List<UserId> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(raw(org, OrgRole.VIEWER, UserStatus.ACTIVE).id());
        }
        return out;
    }

    private static String code(Throwable t) {
        return ((ConflictException) t).code();
    }

    @Test
    void createWithNameOnly() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "Payments", null, null);
        assertThat(t.archived()).isFalse();
        assertThat(t.memberIds()).isEmpty();
        assertThat(events.of(TeamCreated.class)).singleElement().satisfies(e -> {
            assertThat(e.teamId()).isEqualTo(t.id());
            assertThat(e.name()).isEqualTo("Payments");
            assertThat(e.onCallScheduleRef()).isNull();
        });
        assertThat(events.of(AuditEvent.class)).singleElement().satisfies(a -> {
            assertThat(a.entityType()).isEqualTo("Team");
            assertThat(a.action()).isEqualTo(AuditEvent.Action.CREATED);
        });
    }

    @Test
    void everyOnCallProviderIsStoredAsAPointer() {
        OrgId org = org();
        for (OnCallProvider p : OnCallProvider.values()) {
            var ref = new OnCallScheduleRef(p, "sch-" + p);
            TeamRecord t = teams.create(org, SYSTEM, "T-" + p, ref, null);
            assertThat(teams.get(org, t.id()).onCallScheduleRef()).isEqualTo(ref);
        }
    }

    @Test
    void replacingMembersReportsAddedAndRemoved() {
        OrgId org = org();
        List<UserId> m = members(org, 6);
        TeamRecord t = teams.create(org, SYSTEM, "Full", null, null);
        teams.setMembers(org, SYSTEM, t.id(), m.subList(0, 5));
        events.clear();
        teams.setMembers(org, SYSTEM, t.id(), List.of(m.get(0), m.get(1), m.get(2), m.get(5)));
        assertThat(events.of(TeamMembershipChanged.class)).singleElement().satisfies(e -> {
            assertThat(e.addedUserIds()).containsExactly(m.get(5));
            assertThat(e.removedUserIds()).containsExactlyInAnyOrder(m.get(3), m.get(4));
        });
    }

    @Test
    void duplicateIdsCollapseAndAnIdenticalListPublishesNothing() {
        OrgId org = org();
        List<UserId> m = members(org, 2);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        TeamRecord after = teams.setMembers(org, SYSTEM, t.id(), List.of(m.get(0), m.get(0), m.get(1)));
        assertThat(after.memberIds()).containsExactlyInAnyOrder(m.get(0), m.get(1));
        events.clear();
        teams.setMembers(org, SYSTEM, t.id(), List.of(m.get(1), m.get(0)));
        assertThat(events.all()).isEmpty();
    }

    @Test
    void emptyMemberListRemovesEveryone() {
        OrgId org = org();
        List<UserId> m = members(org, 3);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.setMembers(org, SYSTEM, t.id(), m);
        events.clear();
        assertThat(teams.setMembers(org, SYSTEM, t.id(), List.of()).memberIds()).isEmpty();
        assertThat(events.of(TeamMembershipChanged.class)).singleElement()
                .satisfies(e -> assertThat(e.removedUserIds()).containsExactlyInAnyOrderElementsOf(m));
    }

    @Test
    void leadsAndEscalationContactsMustBeMembers() {
        OrgId org = org();
        List<UserId> m = members(org, 3);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.setMembers(org, SYSTEM, t.id(), m.subList(0, 2));
        events.clear();
        var updated = teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, false, List.of(m.get(0)), List.of(m.get(1))));
        assertThat(updated.leadIds()).containsExactly(m.get(0));
        assertThat(updated.escalationContactIds()).containsExactly(m.get(1));
        assertThat(events.of(TeamUpdated.class)).hasSize(1);
        assertThatThrownBy(() -> teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, false, List.of(m.get(2)), null)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, false, null, List.of(m.get(2)))))
                .isInstanceOf(ValidationException.class);
        assertThat(teams.get(org, t.id()).leadIds()).containsExactly(m.get(0));
    }

    @Test
    void createWithLeadsIsRejectedBecauseThereAreNoMembersYet() {
        OrgId org = org();
        UserId u = members(org, 1).get(0);
        assertThatThrownBy(() -> teams.create(org, SYSTEM, "T", null, List.of(u))).isInstanceOf(ValidationException.class);
    }

    @Test
    void removingALeadFromMembersAlsoRemovesTheRole() {
        OrgId org = org();
        List<UserId> m = members(org, 3);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.setMembers(org, SYSTEM, t.id(), m);
        teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, false, List.of(m.get(0)), List.of(m.get(0))));
        TeamRecord after = teams.setMembers(org, SYSTEM, t.id(), List.of(m.get(1), m.get(2)));
        assertThat(after.leadIds()).isEmpty();
        assertThat(after.escalationContactIds()).isEmpty();
    }

    @Test
    void membersMustBelongToTheOrganisation() {
        OrgId a = org();
        OrgId b = org();
        UserId foreign = members(b, 1).get(0);
        TeamRecord t = teams.create(a, SYSTEM, "T", null, null);
        assertThatThrownBy(() -> teams.setMembers(a, SYSTEM, t.id(), List.of(foreign))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> teams.setMembers(a, SYSTEM, t.id(), List.of(new UserId(UUID.randomUUID()))))
                .isInstanceOf(ValidationException.class);
        assertThat(teams.get(a, t.id()).memberIds()).isEmpty();
    }

    @Test
    void renameAndChangeTheScheduleRef() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "Payments", null, null);
        events.clear();
        var ref = new OnCallScheduleRef(OnCallProvider.OPSGENIE, "sch-9");
        TeamRecord after = teams.update(org, SYSTEM, t.id(), new TeamUpdate("Pay", ref, false, null, null));
        assertThat(after.name()).isEqualTo("Pay");
        assertThat(after.onCallScheduleRef()).isEqualTo(ref);
        assertThat(events.of(TeamUpdated.class)).singleElement().satisfies(e -> {
            assertThat(e.name()).isEqualTo("Pay");
            assertThat(e.onCallScheduleRef()).isEqualTo(ref);
        });
        assertThat(teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, true, null, null)).onCallScheduleRef()).isNull();
    }

    @Test
    void anUpdateThatChangesNothingPublishesNothing() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "Payments", null, null);
        events.clear();
        teams.update(org, SYSTEM, t.id(), TeamUpdate.rename("Payments"));
        assertThat(events.all()).isEmpty();
    }

    @Test
    void duplicateNamesAreRejectedIgnoringCaseOnCreateAndRename() {
        OrgId org = org();
        teams.create(org, SYSTEM, "Payments", null, null);
        TeamRecord other = teams.create(org, SYSTEM, "Other", null, null);
        events.clear();
        assertThatThrownBy(() -> teams.create(org, SYSTEM, "Payments", null, null)).satisfies(t -> assertThat(code(t)).isEqualTo("TEAM_NAME_TAKEN"));
        assertThatThrownBy(() -> teams.create(org, SYSTEM, "payments", null, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> teams.update(org, SYSTEM, other.id(), TeamUpdate.rename("PAYMENTS"))).isInstanceOf(ConflictException.class);
        assertThat(teams.get(org, other.id()).name()).isEqualTo("Other");
        assertThat(events.all()).isEmpty();
    }

    @Test
    void sameNameIsFineInAnotherOrganisation() {
        teams.create(org(), SYSTEM, "Payments", null, null);
        assertThat(teams.create(org(), SYSTEM, "Payments", null, null).name()).isEqualTo("Payments");
    }

    @Test
    void blankAndOverlongNamesAreRejectedAndUnicodeIsKept() {
        OrgId org = org();
        assertThatThrownBy(() -> teams.create(org, SYSTEM, " ", null, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> teams.create(org, SYSTEM, "x".repeat(101), null, null)).isInstanceOf(ValidationException.class);
        assertThat(teams.create(org, SYSTEM, "Équipe 🔥", null, null).name()).isEqualTo("Équipe 🔥");
    }

    @Test
    void archiveKeepsTheTeamReadableAndFreesItsName() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "Legacy", null, null);
        events.clear();
        TeamRecord archived = teams.archive(org, SYSTEM, t.id());
        assertThat(archived.archived()).isTrue();
        assertThat(teams.get(org, t.id()).archived()).isTrue();
        assertThat(events.of(TeamArchived.class)).singleElement().satisfies(e -> assertThat(e.teamId()).isEqualTo(t.id()));
        assertThat(teams.create(org, SYSTEM, "Legacy", null, null).archived()).isFalse();
        assertThat(teams.list(org, false)).hasSize(1);
        assertThat(teams.list(org, true)).hasSize(2);
    }

    @Test
    void archivingTwiceIsANoOp() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.archive(org, SYSTEM, t.id());
        events.clear();
        teams.archive(org, SYSTEM, t.id());
        assertThat(events.all()).isEmpty();
    }

    @Test
    void archivedTeamsAreReadOnly() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.archive(org, SYSTEM, t.id());
        assertThatThrownBy(() -> teams.update(org, SYSTEM, t.id(), TeamUpdate.rename("New"))).satisfies(e -> assertThat(code(e)).isEqualTo("TEAM_ARCHIVED"));
        assertThatThrownBy(() -> teams.setMembers(org, SYSTEM, t.id(), List.of())).isInstanceOf(ConflictException.class);
    }

    @Test
    void unknownAndForeignTeamsAreNotFound() {
        OrgId a = org();
        OrgId b = org();
        TeamRecord inB = teams.create(b, SYSTEM, "B-team", null, null);
        assertThatThrownBy(() -> teams.get(a, inB.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> teams.archive(a, SYSTEM, new TeamId(UUID.randomUUID()))).isInstanceOf(NotFoundException.class);
        assertThat(teams.get(b, inB.id()).archived()).isFalse();
    }

    @Test
    void thereIsNoDeleteOnTheService() {
        assertThat(TeamService.class.getDeclaredMethods()).extracting(m -> m.getName())
                .noneMatch(n -> n.startsWith("delete") || n.startsWith("remove"));
    }

    @Test
    void deactivatedMembersStayInTheTeam() {
        OrgId org = org();
        UserRecord m = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.setMembers(org, SYSTEM, t.id(), List.of(m.id()));
        service.deactivate(org, SYSTEM, m.id());
        assertThat(teams.get(org, t.id()).memberIds()).containsExactly(m.id());
        assertThat(directory.escalationContacts(org, t.id())).isEmpty();
    }

    // ---- primary team (USR-012/030/031, TEAM-023)

    @Test
    void primaryTeamMustBeOneOfTheUsersTeams() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        TeamRecord mine = teams.create(org, SYSTEM, "Mine", null, null);
        TeamRecord notMine = teams.create(org, SYSTEM, "NotMine", null, null);
        teams.setMembers(org, SYSTEM, mine.id(), List.of(u.id()));
        events.clear();
        assertThat(service.setPrimaryTeam(org, SYSTEM, u.id(), mine.id()).primaryTeamId()).isEqualTo(mine.id());
        assertThat(events.of(UserUpdated.class)).hasSize(1);
        assertThatThrownBy(() -> service.setPrimaryTeam(org, SYSTEM, u.id(), notMine.id())).isInstanceOf(ValidationException.class);
        assertThat(reload(u).primaryTeamId()).isEqualTo(mine.id());
        assertThat(service.setPrimaryTeam(org, SYSTEM, u.id(), null).primaryTeamId()).isNull();
    }

    @Test
    void anotherOrgsTeamIsRejectedWithoutLeakingItsExistence() {
        OrgId a = org();
        OrgId b = org();
        UserRecord u = raw(a, OrgRole.RESPONDER, UserStatus.ACTIVE);
        TeamRecord foreign = teams.create(b, SYSTEM, "Foreign", null, null);
        assertThatThrownBy(() -> service.setPrimaryTeam(a, SYSTEM, u.id(), foreign.id())).isInstanceOf(ValidationException.class);
    }

    @Test
    void removingAUserFromTheirPrimaryTeamClearsIt() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.setMembers(org, SYSTEM, t.id(), List.of(u.id()));
        service.setPrimaryTeam(org, SYSTEM, u.id(), t.id());
        teams.setMembers(org, SYSTEM, t.id(), List.of());
        assertThat(reload(u).primaryTeamId()).isNull();
        assertThat(reload(u).teamIds()).isEmpty();
    }

    @Test
    void archivingATeamHidesItFromUserTeamIds() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        TeamRecord t = teams.create(org, SYSTEM, "T", null, null);
        teams.setMembers(org, SYSTEM, t.id(), List.of(u.id()));
        assertThat(reload(u).teamIds()).containsExactly(t.id());
        teams.archive(org, SYSTEM, t.id());
        assertThat(reload(u).teamIds()).isEmpty();
    }

    // ---- scale and concurrency (TEAM-025/027)

    @Test
    void fiveThousandMembersAreStoredAndReported() {
        OrgId org = org();
        List<UserId> m = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            m.add(raw(org, OrgRole.VIEWER, UserStatus.ACTIVE).id());
        }
        TeamRecord t = teams.create(org, SYSTEM, "Big", null, null);
        events.clear();
        assertThat(teams.setMembers(org, SYSTEM, t.id(), m).memberIds()).hasSize(5000);
        assertThat(events.of(TeamMembershipChanged.class)).singleElement().satisfies(e -> assertThat(e.addedUserIds()).hasSize(5000));
    }

    @Test
    void concurrentCreatesWithTheSameNameAdmitOne() throws Exception {
        OrgId org = org();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> fs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Callable<Object> c = () -> {
                go.await();
                try {
                    return teams.create(org, SYSTEM, "X", null, null);
                } catch (ConflictException e) {
                    return e;
                }
            };
            fs.add(pool.submit(c));
        }
        go.countDown();
        List<Object> results = new ArrayList<>();
        for (Future<Object> f : fs) {
            results.add(f.get());
        }
        pool.shutdown();
        assertThat(results.stream().filter(r -> r instanceof TeamRecord)).hasSize(1);
        assertThat(results.stream().filter(r -> r instanceof ConflictException)).hasSize(1);
    }
}
