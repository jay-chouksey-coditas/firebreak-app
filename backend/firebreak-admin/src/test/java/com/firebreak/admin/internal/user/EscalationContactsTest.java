package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.UserStatus;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EscalationContactsTest {

    private static UserId u() {
        return new UserId(UUID.randomUUID());
    }

    private final UserId m1 = u(), m2 = u(), m3 = u(), m4 = u();

    private TeamRecord team(List<UserId> members, List<UserId> leads, List<UserId> contacts) {
        return new TeamRecord(new TeamId(UUID.randomUUID()), new OrgId(UUID.randomUUID()), "T", null, false,
                Instant.EPOCH, members, leads, contacts);
    }

    private static Map<UserId, UserStatus> status(Object... pairs) {
        Map<UserId, UserStatus> m = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            m.put((UserId) pairs[i], (UserStatus) pairs[i + 1]);
        }
        return m;
    }

    @Test
    void escalationContactsComeFirst() {
        var t = team(List.of(m1, m2, m3), List.of(m1), List.of(m2));
        assertThat(EscalationContacts.choose(t, status(m1, UserStatus.ACTIVE, m2, UserStatus.ACTIVE, m3, UserStatus.ACTIVE)))
                .containsExactly(m2);
    }

    @Test
    void fallsBackToLeads() {
        var t = team(List.of(m1, m2), List.of(m1), List.of());
        assertThat(EscalationContacts.choose(t, status(m1, UserStatus.ACTIVE, m2, UserStatus.ACTIVE))).containsExactly(m1);
    }

    @Test
    void fallsBackToAllActiveMembers() {
        var t = team(List.of(m1, m2, m3), List.of(), List.of());
        assertThat(EscalationContacts.choose(t, status(m1, UserStatus.ACTIVE, m2, UserStatus.ACTIVE, m3, UserStatus.ACTIVE)))
                .containsExactly(m1, m2, m3);
    }

    @Test
    void onlyActiveUsersAreChosen() {
        var t = team(List.of(m1, m2, m3, m4), List.of(), List.of());
        assertThat(EscalationContacts.choose(t, status(m1, UserStatus.INVITED, m2, UserStatus.DEACTIVATED,
                m3, UserStatus.ANONYMISED, m4, UserStatus.ACTIVE))).containsExactly(m4);
    }

    @Test
    void allContactsDeactivatedFallsBackToLeads() {
        var t = team(List.of(m1, m2), List.of(m1), List.of(m2));
        assertThat(EscalationContacts.choose(t, status(m1, UserStatus.ACTIVE, m2, UserStatus.DEACTIVATED))).containsExactly(m1);
    }

    @Test
    void nobodyActiveOrNoMembersGivesAnEmptyList() {
        assertThat(EscalationContacts.choose(team(List.of(), List.of(), List.of()), Map.of())).isEmpty();
        assertThat(EscalationContacts.choose(team(List.of(m1), List.of(), List.of()), status(m1, UserStatus.DEACTIVATED))).isEmpty();
    }
}
