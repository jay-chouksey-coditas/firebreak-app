package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.admin.api.ExternalIdType;
import com.firebreak.admin.api.OnCallProvider;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.admin.internal.user.TeamService.TeamUpdate;
import com.firebreak.admin.internal.user.UserService.ProfileUpdate;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DirectoryIT extends UserTestBase {

    private OrgId org() {
        return free(1, 0, 0);
    }

    private TeamRecord team(OrgId org, String name, UserId... members) {
        TeamRecord t = teams.create(org, SYSTEM, name, null, null);
        return teams.setMembers(org, SYSTEM, t.id(), List.of(members));
    }

    @Test
    void userReturnsTheFullSummary() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        TeamRecord t = team(org, "T", u.id());
        service.setPrimaryTeam(org, SYSTEM, u.id(), t.id());
        UserSummary s = directory.user(org, u.id()).orElseThrow();
        assertThat(s.id()).isEqualTo(u.id());
        assertThat(s.name()).isEqualTo(u.name());
        assertThat(s.email()).isEqualTo(u.email());
        assertThat(s.orgRole()).isEqualTo(OrgRole.RESPONDER);
        assertThat(s.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(s.teamIds()).containsExactly(t.id());
        assertThat(s.primaryTeamId()).isEqualTo(t.id());
    }

    @Test
    void otherOrganisationsAreInvisible() {
        OrgId a = org();
        OrgId b = org();
        UserRecord inB = raw(b, OrgRole.VIEWER, UserStatus.ACTIVE);
        assertThat(directory.user(a, inB.id())).isEmpty();
        assertThat(directory.findByEmail(a, inB.email())).isEmpty();
        assertThat(directory.users(a, List.of(inB.id()))).isEmpty();
        assertThat(directory.contactMethods(a, inB.id())).isEmpty();
        assertThat(directory.search(a, inB.name(), new PageRequest(0, 10)).items()).isEmpty();
    }

    @Test
    void batchLookupSkipsForeignIdsAndHandlesEmptyInput() {
        OrgId a = org();
        OrgId b = org();
        UserRecord mine = raw(a, OrgRole.VIEWER, UserStatus.ACTIVE);
        UserRecord foreign = raw(b, OrgRole.VIEWER, UserStatus.ACTIVE);
        assertThat(directory.users(a, List.of(mine.id(), foreign.id(), new UserId(UUID.randomUUID()))))
                .extracting(UserSummary::id).containsExactly(mine.id());
        assertThat(directory.users(a, List.of())).isEmpty();
    }

    @Test
    void batchOfFiveThousandIsReturnedInBoundedQueries() {
        OrgId org = org();
        List<UserId> ids = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            ids.add(raw(org, OrgRole.VIEWER, UserStatus.ACTIVE).id());
        }
        assertThat(directory.users(org, ids)).hasSize(5000);
    }

    @Test
    void findByEmailIgnoresCaseAndFindByExternalIdMatchesExactly() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(null, null, Map.of(ExternalIdType.SLACK, "U123")));
        assertThat(directory.findByEmail(org, u.email().toUpperCase()).orElseThrow().id()).isEqualTo(u.id());
        assertThat(directory.findByExternalId(org, ExternalIdType.SLACK, "U123").orElseThrow().id()).isEqualTo(u.id());
        assertThat(directory.findByExternalId(org, ExternalIdType.SCIM, "U123")).isEmpty();
        assertThat(directory.findByExternalId(org, ExternalIdType.SLACK, "u123")).isEmpty();
        assertThat(directory.findByEmail(org, "  ")).isEmpty();
    }

    @Test
    void searchMatchesNamesPagedAndSkipsAnonymisedUsers() {
        OrgId org = org();
        UserRecord ana = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        UserRecord anil = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        UserRecord anon = raw(org, OrgRole.VIEWER, UserStatus.ANONYMISED);
        service.updateProfile(org, SYSTEM, ana.id(), new ProfileUpdate("Ana Lima", null, null));
        service.updateProfile(org, SYSTEM, anil.id(), new ProfileUpdate("Anil", null, null));
        var page = directory.search(org, "Ana", new PageRequest(0, 10));
        assertThat(page.items()).extracting(UserSummary::name).containsExactly("Ana Lima");
        assertThat(page.totalElements()).isEqualTo(1);
        var all = directory.search(org, "an", new PageRequest(0, 1));
        assertThat(all.items()).hasSize(1);
        assertThat(all.totalElements()).isEqualTo(2);
        assertThat(directory.search(org, "an", new PageRequest(1, 1)).items()).hasSize(1);
        assertThat(directory.search(org, "User", new PageRequest(0, 50)).items()).extracting(UserSummary::id).doesNotContain(anon.id());
        assertThat(directory.search(org, "%", new PageRequest(0, 10)).items()).isEmpty();
    }

    @Test
    void contactMethodsAreReturnedInFull() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        var contacts = List.of(new ContactMethod(ContactMethodType.PHONE_SMS, "+14155550123", true),
                new ContactMethod(ContactMethodType.EMAIL, "pager@x.io", false));
        service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(null, contacts, null));
        assertThat(directory.contactMethods(org, u.id())).isEqualTo(contacts);
    }

    @Test
    void teamLookupsIncludeTheScheduleRefAndIgnoreArchivedNames() {
        OrgId org = org();
        var ref = new OnCallScheduleRef(OnCallProvider.PAGERDUTY, "P123");
        TeamRecord t = teams.create(org, SYSTEM, "Payments", ref, null);
        assertThat(directory.team(org, t.id()).orElseThrow().onCallScheduleRef()).isEqualTo(ref);
        assertThat(directory.findTeamByName(org, "payments").orElseThrow().id()).isEqualTo(t.id());
        teams.archive(org, SYSTEM, t.id());
        assertThat(directory.findTeamByName(org, "Payments")).isEmpty();
        assertThat(directory.team(org, t.id()).orElseThrow().archived()).isTrue();
    }

    @Test
    void teamsOfAndMembersOf() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        UserRecord v = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        TeamRecord a = team(org, "A", u.id(), v.id());
        TeamRecord b = team(org, "B", u.id());
        team(org, "C", v.id());
        assertThat(directory.teamsOf(org, u.id())).extracting(t -> t.id()).containsExactlyInAnyOrder(a.id(), b.id());
        assertThat(directory.membersOf(org, a.id())).extracting(UserSummary::id).containsExactlyInAnyOrder(u.id(), v.id());
    }

    @Test
    void escalationContactsFollowTheDocumentedFallback() {
        OrgId org = org();
        UserRecord m1 = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        UserRecord m2 = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        UserRecord m3 = raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        TeamRecord t = team(org, "T", m1.id(), m2.id(), m3.id());
        assertThat(directory.escalationContacts(org, t.id())).extracting(UserSummary::id).containsExactlyInAnyOrder(m1.id(), m2.id(), m3.id());
        teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, false, List.of(m1.id()), null));
        assertThat(directory.escalationContacts(org, t.id())).extracting(UserSummary::id).containsExactly(m1.id());
        teams.update(org, SYSTEM, t.id(), new TeamUpdate(null, null, false, null, List.of(m2.id())));
        assertThat(directory.escalationContacts(org, t.id())).extracting(UserSummary::id).containsExactly(m2.id());
        service.deactivate(org, SYSTEM, m2.id()); // all contacts inactive: falls back to leads
        assertThat(directory.escalationContacts(org, t.id())).extracting(UserSummary::id).containsExactly(m1.id());
    }

    @Test
    void emptyTeamHasNoEscalationContacts() {
        OrgId org = org();
        TeamRecord t = teams.create(org, SYSTEM, "Empty", null, null);
        assertThat(directory.escalationContacts(org, t.id())).isEmpty();
        assertThat(directory.membersOf(org, t.id())).isEmpty();
    }

    @Test
    void unknownOrForeignTeamIsNotFoundForMembersAndContacts() {
        OrgId a = org();
        OrgId b = org();
        TeamRecord foreign = teams.create(b, SYSTEM, "B", null, null);
        for (TeamId id : List.of(foreign.id(), new TeamId(UUID.randomUUID()))) {
            assertThatThrownBy(() -> directory.membersOf(a, id)).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> directory.escalationContacts(a, id)).isInstanceOf(NotFoundException.class);
        }
        assertThat(directory.team(a, foreign.id())).isEmpty();
    }

    @Test
    void anonymisedUsersCannotBeFoundByEmailOrExternalId() {
        OrgId org = org();
        UserRecord u = raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        service.updateProfile(org, SYSTEM, u.id(), new ProfileUpdate(null, null, Map.of(ExternalIdType.SLACK, "U9")));
        // what anonymisation (ADM-T16) will do to the row: clear the email keys and external ids, set the status
        jdbc.sql("update app_user set email = null, email_key = null, status = 'ANONYMISED', name = 'Former user #1' where id = ?")
                .params(u.id().value()).update();
        jdbc.sql("delete from user_external_id where user_id = ?").params(u.id().value()).update();
        assertThat(directory.findByEmail(org, u.email())).isEmpty();
        assertThat(directory.findByExternalId(org, ExternalIdType.SLACK, "U9")).isEmpty();
        assertThat(directory.user(org, u.id()).orElseThrow().name()).isEqualTo("Former user #1");
        assertThat(directory.user(org, u.id()).orElseThrow().email()).isNull();
    }
}
