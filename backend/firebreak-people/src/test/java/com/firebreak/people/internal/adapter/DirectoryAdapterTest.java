package com.firebreak.people.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.admin.api.Directory;
import com.firebreak.admin.api.OnCallProvider;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.TeamSummary;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.UserSummary;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.OnCallTool;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** PPL-T14: DirectoryPort over admin.api.Directory (mapping of status, role, team reference). */
class DirectoryAdapterTest {

    final Directory directory = mock(Directory.class);
    final DirectoryAdapter adapter = new DirectoryAdapter(directory);
    final OrgId org = new OrgId(UUID.randomUUID());

    private static UserSummary user(UserStatus status, String email) {
        return new UserSummary(new UserId(UUID.randomUUID()), "Bob", email, OrgRole.RESPONDER, status, UserSource.MANUAL, List.of(), null);
    }

    @Test
    void activeAndInvitedUsersAreActiveOthersAreNot() {
        for (UserStatus s : UserStatus.values()) {
            UserSummary u = user(s, "bob@example.test");
            when(directory.user(org, u.id())).thenReturn(Optional.of(u));
            var ref = adapter.user(org, u.id()).orElseThrow();
            assertThat(ref.active()).as(s.name()).isEqualTo(s == UserStatus.ACTIVE || s == UserStatus.INVITED);
            assertThat(ref.name()).isEqualTo("Bob");
            assertThat(ref.role()).isEqualTo(OrgRole.RESPONDER);
        }
    }

    @Test
    void unknownUserIsEmpty() {
        UserId id = new UserId(UUID.randomUUID());
        when(directory.user(org, id)).thenReturn(Optional.empty());
        assertThat(adapter.user(org, id)).isEmpty();
    }

    @Test
    void emailLookupIsTrimmedAndBlankNeverReachesTheDirectory() {
        UserSummary u = user(UserStatus.ACTIVE, "bob@example.test");
        when(directory.findByEmail(org, "bob@example.test")).thenReturn(Optional.of(u));
        assertThat(adapter.userByEmail(org, "  bob@example.test ")).isPresent();
        assertThat(adapter.userByEmail(org, " ")).isEmpty();
        assertThat(adapter.userByEmail(org, null)).isEmpty();
    }

    @Test
    void contactMethodsAreRelayed() {
        UserId id = new UserId(UUID.randomUUID());
        var sms = new ContactMethod(ContactMethodType.PHONE_SMS, "+4915000000002", true);
        when(directory.contactMethods(org, id)).thenReturn(List.of(sms));
        assertThat(adapter.contactMethods(org, id)).containsExactly(sms);
    }

    @Test
    void escalationContactsDropInactiveUsers() {
        TeamId team = new TeamId(UUID.randomUUID());
        UserSummary active = user(UserStatus.ACTIVE, "a@example.test");
        UserSummary gone = user(UserStatus.DEACTIVATED, "b@example.test");
        when(directory.escalationContacts(org, team)).thenReturn(List.of(active, gone));
        assertThat(adapter.escalationContacts(org, team)).extracting(r -> r.id()).containsExactly(active.id());
    }

    @Test
    void teamReferenceMapsTheProviderAndExistenceIgnoresArchivedTeams() {
        TeamId withRef = new TeamId(UUID.randomUUID());
        TeamId archived = new TeamId(UUID.randomUUID());
        when(directory.team(org, withRef)).thenReturn(Optional.of(new TeamSummary(withRef, "pay", List.of(), List.of(), List.of(),
                new OnCallScheduleRef(OnCallProvider.OPSGENIE, "sched-1"), false)));
        when(directory.team(org, archived)).thenReturn(Optional.of(new TeamSummary(archived, "old", List.of(), List.of(), List.of(), null, true)));
        var ref = adapter.teamOnCallRef(org, withRef).orElseThrow();
        assertThat(ref.tool()).isEqualTo(OnCallTool.OPSGENIE);
        assertThat(ref.externalId()).isEqualTo("sched-1");
        assertThat(adapter.teamExists(org, withRef)).isTrue();
        assertThat(adapter.teamExists(org, archived)).isFalse();
        assertThat(adapter.teamExists(org, new TeamId(UUID.randomUUID()))).isFalse();
    }
}
