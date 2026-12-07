package com.firebreak.people.internal.paging;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.IncidentId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageRecipient;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-PAGE-011..015, 055, 056, 063; SEAT-001, 007, 021, 022, 030..032, 034. Who a page reaches, and provisional accounts. */
class RecipientResolverTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    private PageView page(PageTarget t) {
        return f.paging.page(f.w.inc1, t, PageOptions.none());
    }

    private static List<UserId> users(PageView v) {
        return v.recipients().stream().map(PageRecipient::userId).toList();
    }

    @Test
    void teamWithEscalationContactsPagesOnlyThem() {
        assertThat(users(page(PageTarget.team(f.w.teamPay)))).containsExactly(f.w.bob);
    }

    @Test
    void teamWithoutContactsPagesItsLeads() {
        assertThat(users(page(PageTarget.team(f.w.teamLeads)))).containsExactly(f.w.carol);
    }

    @Test
    void teamWithoutLeadsPagesActiveMembersOnly() {
        PageView v = page(PageTarget.team(f.w.teamFlat));
        assertThat(users(v)).containsExactly(f.w.dan);
        assertThat(v.deliveries()).singleElement().satisfies(d -> assertThat(d.recipient()).isEqualTo("Dan"));
    }

    @Test
    void deactivatedEscalationContactIsSkipped() {
        f.w.directory.team(f.w.teamPay, f.w.orgA, List.of(f.w.bob, f.w.carol), List.of(f.w.carol), List.of(f.w.rita, f.w.dan), null);
        assertThat(users(page(PageTarget.team(f.w.teamPay)))).containsExactly(f.w.dan);
    }

    @Test
    void aTeamOfTwoHundredIsPagedInOneDispatch() {
        List<UserId> members = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            UserId u = new UserId(UUID.randomUUID());
            f.w.directory.addUser(f.w.orgA, u, "Member " + i, "m" + i + "@example.test", OrgRole.RESPONDER, true);
            members.add(u);
        }
        TeamId big = new TeamId(UUID.randomUUID());
        f.w.directory.team(big, f.w.orgA, members, List.of(), List.of(), null);
        PageView v = page(PageTarget.team(big));
        assertThat(v.recipients()).hasSize(200);
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.push.calls).hasSize(200);
        assertThat(f.dispatches).hasSize(1);
        assertThat(f.dispatches.get(0).latency()).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void responderWithoutEmailIsShownByNameAndGetsNoAccount() {
        f.pagerduty.responders = List.of(named("Name Only", null));
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.recipients()).singleElement().satisfies(r -> {
            assertThat(r.userId()).isNull();
            assertThat(r.displayName()).isEqualTo("Name Only");
        });
        assertThat(f.w.paged.provisioned).isEmpty();
        assertThat(f.w.paged.grants).isEmpty();
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
    }

    @Test
    void unknownEmailGetsAProvisionalViewerWithPagedParticipation() {
        f.pagerduty.responders = List.of(named("Newbie", "newbie@ext.test"));
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(f.w.paged.provisioned).containsExactly("newbie@ext.test");
        UserId created = v.recipients().get(0).userId();
        assertThat(created).isNotNull();
        assertThat(v.recipients().get(0).displayName()).isEqualTo("Newbie");
        assertThat(f.w.paged.grants).singleElement().satisfies(g -> {
            assertThat(g.user()).isEqualTo(created);
            assertThat(g.incident()).isEqualTo(f.w.inc1);
        });
        assertThat(f.w.incidents.memberCalls).anySatisfy(c -> assertThat(c.user()).isEqualTo(created));
    }

    @Test
    void emailMatchingIgnoresCaseAndCreatesNoAccount() {
        f.pagerduty.responders = List.of(named("Bobby", "BOB@Example.TEST"));
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(users(v)).containsExactly(f.w.bob);
        assertThat(f.w.paged.provisioned).isEmpty();
    }

    @Test
    void theSameUnknownResponderPagedTwiceIsOneAccount() {
        f.pagerduty.responders = List.of(named("Zoë Ångström 李", "zoe.a@ext.test"));
        PageView a = page(PageTarget.service(f.w.svcPd));
        PageView b = page(PageTarget.service(f.w.svcPd));
        assertThat(users(a)).isEqualTo(users(b));
        assertThat(f.w.paged.provisioned).hasSize(1);
        assertThat(a.recipients().get(0).displayName()).isEqualTo("Zoë Ångström 李");
        f.w.incidents.add(new com.firebreak.people.internal.port.IncidentPort.IncidentInfo(new IncidentId(UUID.randomUUID()), f.w.orgA, 7L, "Second",
                "SEV3", false, false, java.util.Set.of()));
        assertThat(f.w.paged.grants).hasSize(2);
    }

    @Test
    void aFailingProvisioningStillTriggersTheToolPageAndShowsTheName() {
        f.w.paged.failProvision = true;
        f.pagerduty.responders = List.of(named("Newbie", "newbie@ext.test"));
        PageView v = page(PageTarget.service(f.w.svcPd));
        assertThat(v.state()).isEqualTo(PageState.DISPATCHED);
        assertThat(f.pagerduty.triggers).hasSize(1);
        assertThat(v.recipients()).singleElement().satisfies(r -> {
            assertThat(r.userId()).isNull();
            assertThat(r.displayName()).isEqualTo("Newbie");
        });
    }

    @Test
    void personPageUsesTheDefaultChannelOrderOfTheOrganisation() {
        f.settings.update(f.w.orgA, new PeopleSettings(List.of(PageChannel.SMS, PageChannel.VOICE, PageChannel.PUSH), Duration.ofMinutes(5), null));
        PageView v = page(PageTarget.person(f.w.bob));
        assertThat(v.deliveries()).singleElement().satisfies(d -> assertThat(d.channel()).isEqualTo(PageChannel.SMS));
    }
}
