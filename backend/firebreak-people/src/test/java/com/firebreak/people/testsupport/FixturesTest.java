package com.firebreak.people.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.people.api.OnCallTool;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Test world sanity (test.md 1.5): the fixtures behave the way the other tests rely on. */
class FixturesTest {

    private final Fixtures.World w = Fixtures.world();

    @Test
    void fixturesBuildTheTestPlanWorld() {
        assertThat(w.directory.escalationContacts(w.orgA, w.teamPay)).extracting(u -> u.id()).containsExactly(w.bob);
        assertThat(w.directory.escalationContacts(w.orgA, w.teamLeads)).extracting(u -> u.id()).containsExactly(w.carol);
        // rita is deactivated and so excluded
        assertThat(w.directory.escalationContacts(w.orgA, w.teamFlat)).extracting(u -> u.id()).containsExactly(w.dan);
        assertThat(w.directory.escalationContacts(w.orgA, w.teamEmpty)).isEmpty();
        assertThat(w.directory.escalationContacts(w.orgB, w.teamPay)).isEmpty();
    }

    @Test
    void usersContactsAndRoles() {
        assertThat(w.directory.contactMethods(w.orgA, w.bob)).hasSize(2);
        assertThat(w.directory.contactMethods(w.orgA, w.carol)).hasSize(1);
        assertThat(w.directory.contactMethods(w.orgA, w.nick)).isEmpty();
        assertThat(w.access.roleOf(w.orgA, w.alice)).isEqualTo(OrgRole.ADMIN);
        assertThat(w.access.roleOf(w.orgA, w.vera)).isEqualTo(OrgRole.VIEWER);
        assertThat(w.directory.user(w.orgA, w.zoe)).isEmpty();
        assertThat(w.directory.user(w.orgB, w.zoe)).isPresent();
        assertThat(w.directory.user(w.orgA, w.uma).orElseThrow().name()).contains("山田");
        assertThat(w.directory.userByEmail(w.orgA, "BOB@example.test")).isPresent();
    }

    @Test
    void servicesAndIncidents() {
        assertThat(w.catalog.service(w.orgA, w.svcPd).orElseThrow().onCall().tool()).isEqualTo(OnCallTool.PAGERDUTY);
        assertThat(w.catalog.service(w.orgA, w.svcNone).orElseThrow().onCall()).isNull();
        assertThat(w.catalog.service(w.orgA, w.svcOrphan).orElseThrow().owningTeam()).isNull();
        assertThat(w.incidents.canView(w.incR, w.carol)).isFalse();
        assertThat(w.incidents.canView(w.incR, w.bob)).isTrue();
        assertThat(w.incidents.canEdit(w.inc1, w.vera)).isFalse();
        assertThat(w.incidents.canEdit(w.inc1, w.carol)).isTrue();
        assertThat(w.incidents.incident(w.incB)).isEmpty();
        assertThat(w.incidents.incident(w.incRes).orElseThrow().ended()).isTrue();
    }

    @Test
    void mutableClockAdvances() {
        MutableClock clock = new MutableClock(PeopleFixture.T0);
        clock.advance(Duration.ofMinutes(5));
        assertThat(clock.instant()).isEqualTo(PeopleFixture.T0.plus(Duration.ofMinutes(5)));
    }

    @Test
    void peopleFixtureMigratesTheSchema() {
        PeopleFixture f = new PeopleFixture();
        assertThat(f.jdbc.sql("select count(*) from people_page").query(Integer.class).single()).isZero();
        assertThat(f.roles.list(f.w.orgA, false)).hasSize(4);
    }
}
