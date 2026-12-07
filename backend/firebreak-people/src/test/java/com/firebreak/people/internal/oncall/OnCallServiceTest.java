package com.firebreak.people.internal.oncall;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.people.api.OnCallAnswer;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallSource;
import com.firebreak.people.api.OnCallWarning;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-ONCALL-001..011, 020, 022, 025, 026, 030..038; EVT-028. */
class OnCallServiceTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.bob);
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    @Test
    void eachServiceUsesTheProviderOfItsReference() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        f.opsgenie.responders = List.of(named("Carol", "carol@example.test"));
        f.grafana.responders = List.of(named("Dan", "dan@example.test"));
        OnCallAnswer pd = f.oncall.forService(f.w.svcPd);
        OnCallAnswer og = f.oncall.forService(f.w.svcOg);
        OnCallAnswer gr = f.oncall.forService(f.w.svcGr);
        assertThat(pd.source()).isEqualTo(OnCallSource.PAGERDUTY);
        assertThat(og.source()).isEqualTo(OnCallSource.OPSGENIE);
        assertThat(gr.source()).isEqualTo(OnCallSource.GRAFANA_ONCALL);
        assertThat(pd.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.bob);
        assertThat(og.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.carol);
        assertThat(gr.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.dan);
        assertThat(pd.stale()).isFalse();
        assertThat(pd.warning()).isNull();
        assertThat(pd.fetchedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(f.pagerduty.lookups.get()).isEqualTo(1);
        assertThat(f.opsgenie.lookups.get()).isEqualTo(1);
        assertThat(f.grafana.lookups.get()).isEqualTo(1);
    }

    @Test
    void teamUsesItsTeamReference() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        OnCallAnswer a = f.oncall.forTeam(f.w.teamPd);
        assertThat(a.source()).isEqualTo(OnCallSource.PAGERDUTY);
        assertThat(a.targetRef()).isEqualTo("team:" + f.w.teamPd.value());
        assertThat(f.pagerduty.lookups.get()).isEqualTo(1);
    }

    @Test
    void incidentAnswersListAffectedServicesThenRelatedOnes() {
        f.w.catalog.related(f.w.svcPd, f.w.svcGr, f.w.svcOg);
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        List<OnCallAnswer> answers = f.oncall.forIncident(f.w.inc1);
        assertThat(answers).hasSize(3);
        assertThat(answers.subList(0, 2)).extracting(OnCallAnswer::targetRef)
                .containsExactlyInAnyOrder("service:" + f.w.svcPd.value(), "service:" + f.w.svcOg.value());
        assertThat(answers.get(2).targetRef()).isEqualTo("service:" + f.w.svcGr.value());
        assertThatThrownBy(() -> f.oncall.forIncident(f.w.incB)).isInstanceOf(NotFoundException.class);
        f.w.as(f.w.carol);
        assertThatThrownBy(() -> f.oncall.forIncident(f.w.incR)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void noToolConnectedFallsBackToTheOwningTeam() {
        f.pagerduty.connected = false;
        OnCallAnswer a = f.oncall.forService(f.w.svcPd);
        assertThat(a.source()).isEqualTo(OnCallSource.OWNING_TEAM_FALLBACK);
        assertThat(a.warning()).isEqualTo(OnCallWarning.TOOL_NOT_CONNECTED);
        assertThat(a.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.bob);
        assertThat(f.pagerduty.lookups.get()).isZero();
        // no reference at all
        assertThat(f.oncall.forService(f.w.svcNone).source()).isEqualTo(OnCallSource.OWNING_TEAM_FALLBACK);
    }

    @Test
    void teamFallbackOrderIsContactsThenLeadsThenActiveMembers() {
        assertThat(f.oncall.forTeam(f.w.teamLeads).responders()).extracting(OnCallResponder::userId).containsExactly(f.w.carol);
        // dan only: rita is deactivated
        assertThat(f.oncall.forTeam(f.w.teamFlat).responders()).extracting(OnCallResponder::userId).containsExactly(f.w.dan);
        assertThat(f.oncall.forTeam(f.w.teamEmpty).responders()).isEmpty();
        assertThat(f.oncall.forTeam(f.w.teamEmpty).warning()).isEqualTo(OnCallWarning.TOOL_NOT_CONNECTED);
    }

    @Test
    void displayCacheLivesSixtySeconds() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        f.oncall.forService(f.w.svcPd);
        f.clock.advance(Duration.ofSeconds(59));
        f.oncall.forService(f.w.svcPd);
        assertThat(f.pagerduty.lookups.get()).isEqualTo(1);
        f.clock.advance(Duration.ofSeconds(2));
        f.oncall.forService(f.w.svcPd);
        assertThat(f.pagerduty.lookups.get()).isEqualTo(2);
    }

    @Test
    void cacheIsPerOrganisation() {
        OnCallAnswer a = new OnCallAnswer("service:x", OnCallSource.PAGERDUTY, List.of(), PeopleFixture.T0, false, null);
        f.onCallCache.put(f.w.orgA, "service:x", a);
        assertThat(f.onCallCache.fresh(f.w.orgA, "service:x")).isPresent();
        assertThat(f.onCallCache.fresh(f.w.orgB, "service:x")).isEmpty();
        assertThat(f.onCallCache.lastKnown(new OrgId(UUID.randomUUID()), "service:x")).isEmpty();
    }

    @Test
    void brokenReferenceWarnsAndFallsBackToTheOwningTeam() {
        f.pagerduty.unknownRefs.add("broken-ref");
        OnCallAnswer a = f.oncall.forService(f.w.svcBroken);
        assertThat(a.warning()).isEqualTo(OnCallWarning.REFERENCE_NOT_FOUND);
        assertThat(a.source()).isEqualTo(OnCallSource.OWNING_TEAM_FALLBACK);
        assertThat(a.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.carol);
    }

    @Test
    void respondersAreMatchedToUsersByEmailIgnoringCase() {
        f.pagerduty.responders = List.of(named("Bobby", "BOB@Example.TEST"), named("Stranger", "nobody@example.test"), named("No Email", null),
                named("Ümit 山田 🚒", "uma@example.test"));
        List<OnCallResponder> r = f.oncall.forService(f.w.svcPd).responders();
        assertThat(r.get(0).userId()).isEqualTo(f.w.bob);
        assertThat(r.get(0).name()).isEqualTo("Bobby");
        // unknown email and name-only responders stay name-only: provisioning happens when paging, not when looking up
        assertThat(r.get(1).userId()).isNull();
        assertThat(r.get(2).userId()).isNull();
        assertThat(r.get(3).userId()).isEqualTo(f.w.uma);
        assertThat(r.get(3).name()).isEqualTo("Ümit 山田 🚒");
        assertThat(f.w.paged.provisioned).isEmpty();
    }

    @Test
    void toolReturningNobodyIsExplicit() {
        f.pagerduty.responders = List.of();
        OnCallAnswer a = f.oncall.forService(f.w.svcPd);
        assertThat(a.responders()).isEmpty();
        assertThat(a.source()).isEqualTo(OnCallSource.PAGERDUTY);
        assertThat(a.warning()).isNull();
    }

    @Test
    void serviceWithoutOwnerOrToolWarnsAndUnknownServiceIsNotFound() {
        OnCallAnswer a = f.oncall.forService(f.w.svcOrphan);
        assertThat(a.responders()).isEmpty();
        assertThat(a.warning()).isEqualTo(OnCallWarning.TOOL_NOT_CONNECTED);
        assertThatThrownBy(() -> f.oncall.forService(new ServiceId(UUID.randomUUID()))).isInstanceOf(NotFoundException.class);
        f.w.as(f.w.orgB, f.w.zoe);
        assertThatThrownBy(() -> f.oncall.forService(f.w.svcPd)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aSlowButInTimeToolAnswerIsUsed() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        f.pagerduty.latency = Duration.ofMillis(150);
        OnCallAnswer a = f.oncall.forService(f.w.svcPd);
        assertThat(a.source()).isEqualTo(OnCallSource.PAGERDUTY);
        assertThat(a.stale()).isFalse();
    }

    @Test
    void toolOutageServesTheStaleCacheElseTheOwningTeamAndNeverThrows() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        // no cache yet: a hanging tool gives the owning team
        f.pagerduty.latency = Duration.ofMillis(900);
        OnCallAnswer first = f.oncall.forService(f.w.svcPd);
        assertThat(first.source()).isEqualTo(OnCallSource.OWNING_TEAM_FALLBACK);
        assertThat(first.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.bob);
        // with a cached answer: stale
        f.pagerduty.latency = Duration.ZERO;
        f.pagerduty.responders = List.of(named("Dan", "dan@example.test"));
        f.oncall.forService(f.w.svcPd);
        f.clock.advance(Duration.ofSeconds(90));
        f.pagerduty.failure = new IllegalStateException("tool is down");
        OnCallAnswer stale = f.oncall.forService(f.w.svcPd);
        assertThat(stale.stale()).isTrue();
        assertThat(stale.source()).isEqualTo(OnCallSource.PAGERDUTY);
        assertThat(stale.responders()).extracting(OnCallResponder::userId).containsExactly(f.w.dan);
        assertThat(stale.fetchedAt()).isEqualTo(PeopleFixture.T0);
        // a cache older than 24 h is not used for the fallback
        f.clock.advance(Duration.ofHours(25));
        OnCallAnswer old = f.oncall.forService(f.w.svcPd);
        assertThat(old.source()).isEqualTo(OnCallSource.OWNING_TEAM_FALLBACK);
        assertThat(old.stale()).isFalse();
    }

    @Test
    void anUnreachableProviderCountsAsNotConnected() {
        f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        f.pagerduty.connected = false;
        assertThat(f.oncall.forService(f.w.svcPd).warning()).isEqualTo(OnCallWarning.TOOL_NOT_CONNECTED);
        assertThat(f.oncall.lastKnown(f.w.orgA, "service:" + f.w.svcPd.value())).isEmpty();
    }
}
