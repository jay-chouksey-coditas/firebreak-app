package com.firebreak.admin.internal.paged;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.GrantResult;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.PagedParticipation;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SubscriptionSync;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.api.events.SeatlessParticipationRecorded;
import com.firebreak.admin.api.events.UserCreated;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.admin.internal.plan.PlanService;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.admin.support.FakeAuthEmailSender;
import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PagedParticipationIT extends ApiIT {

    @Autowired PagedParticipation paged;
    @Autowired AccessPolicy access;
    @Autowired SubscriptionSync sync;
    @Autowired PlanService plans;
    @Autowired OrgService orgs;

    private static IncidentId incident() {
        return new IncidentId(UUID.randomUUID());
    }

    private boolean canAct(UserRecord u, IncidentId i) {
        return access.canActInIncident(u.orgId(), new Actor.UserActor(u.id()), i);
    }

    private UserRecord fullFreeOrg() {
        UserRecord admin = signUpAdmin();
        for (int i = 0; i < 4; i++) {
            activeUser(admin, OrgRole.RESPONDER);
        }
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(5);
        return admin;
    }

    private List<SeatlessParticipationRecorded> recorded() {
        return events.of(SeatlessParticipationRecorded.class);
    }

    @Test
    void aViewerPagedOnAFullFreeOrgActsInThatIncidentOnly() { // PAGE-001, 002, 018
        UserRecord admin = fullFreeOrg();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId x = incident();
        IncidentId y = incident();
        assertThat(canAct(viewer, x)).isFalse();
        events.clear();

        assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant())).isEqualTo(GrantResult.GRANTED);
        assertThat(canAct(viewer, x)).isTrue();
        assertThat(canAct(viewer, y)).isFalse();
        assertThat(recorded()).hasSize(1);
        var ev = recorded().get(0);
        assertThat(ev.userId()).isEqualTo(viewer.id());
        assertThat(ev.incidentId()).isEqualTo(x);
        assertThat(ev.adminNotified()).isTrue();
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(5); // no seat was taken
    }

    @Test
    void repeatingTheGrantChangesNothing() { // PAGE-003
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId x = incident();
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant());
        events.clear();
        assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant())).isEqualTo(GrantResult.ALREADY_GRANTED);
        assertThat(recorded()).isEmpty();
        assertThat(rows(admin.orgId())).isEqualTo(1);
    }

    private int rows(OrgId org) {
        return jdbc.sql("select count(*) from paged_grant where org_id = ?").params(org.value()).query(Integer.class).single();
    }

    @Test
    void aSecondIncidentInTheSameMonthIsRecordedButAdminsAreNotNotifiedAgain() { // PAGE-005, 006
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), clock.instant());
        assertThat(notifier.sent).hasSize(1);
        events.clear();

        IncidentId z = incident();
        assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), z, clock.instant())).isEqualTo(GrantResult.GRANTED);
        assertThat(canAct(viewer, z)).isTrue();
        assertThat(recorded()).hasSize(1);
        assertThat(recorded().get(0).adminNotified()).isFalse();
        assertThat(notifier.sent).hasSize(1);

        clock.advance(Duration.ofDays(32));
        events.clear();
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), clock.instant());
        assertThat(recorded().get(0).adminNotified()).isTrue();
        assertThat(notifier.sent).hasSize(2);
    }

    @Test
    void theMonthIsTheOrganisationMonthAndComesFromPagedAt() { // PAGE-025, 026, 029
        UserRecord admin = signUpAdmin();
        orgs.update(admin.orgId(), new Actor.UserActor(admin.id()), new OrgService.SettingsUpdate(null, "Asia/Kolkata"));
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), Instant.parse("2026-11-15T10:00:00Z"));
        events.clear();
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), Instant.parse("2026-11-30T19:00:00Z")); // 1 Dec in IST
        assertThat(recorded().get(0).adminNotified()).isTrue();
        assertThat(recorded().get(0).grantedAt()).isEqualTo(Instant.parse("2026-11-30T19:00:00Z"));

        events.clear();
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), Instant.parse("2026-12-01T10:00:00Z"));
        assertThat(recorded().get(0).adminNotified()).isFalse();
    }

    @Test
    void peopleWithAPaidRoleNeedNoGrant() { // PAGE-007, 008
        UserRecord admin = signUpAdmin();
        UserRecord responder = activeUser(admin, OrgRole.RESPONDER);
        events.clear();
        assertThat(paged.grantPagedParticipation(admin.orgId(), responder.id(), incident(), clock.instant())).isEqualTo(GrantResult.NOT_NEEDED);
        assertThat(paged.grantPagedParticipation(admin.orgId(), admin.id(), incident(), clock.instant())).isEqualTo(GrantResult.NOT_NEEDED);
        assertThat(rows(admin.orgId())).isZero();
        assertThat(recorded()).isEmpty();
    }

    @Test
    void endingStopsAccessAndANewPageOpensItAgain() { // PAGE-009, 023, 031, 032
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId x = incident();
        paged.endPagedParticipation(admin.orgId(), viewer.id(), x); // nothing to end: no-op
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant());
        paged.endPagedParticipation(admin.orgId(), viewer.id(), x);
        assertThat(canAct(viewer, x)).isFalse();
        assertThat(jdbc.sql("select status from paged_grant where user_id = ?").params(viewer.id().value()).query(String.class).single())
                .isEqualTo("ENDED");
        assertThat(jdbc.sql("select ended_at from paged_grant where user_id = ?").params(viewer.id().value())
                .query(java.time.OffsetDateTime.class).optional()).isPresent();

        assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant())).isEqualTo(GrantResult.GRANTED);
        assertThat(canAct(viewer, x)).isTrue();
        assertThat(rows(admin.orgId())).isEqualTo(1);
    }

    @Test
    void otherOrganisationsAndInactiveUsersAreRefused() { // PAGE-019, 033
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        assertThatThrownBy(() -> paged.grantPagedParticipation(admin.orgId(), other.id(), incident(), clock.instant()))
                .isInstanceOf(NotFoundException.class);
        users.deactivate(admin.orgId(), new Actor.UserActor(admin.id()), viewer.id());
        assertThatThrownBy(() -> paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), clock.instant()))
                .isInstanceOf(ConflictException.class);
        assertThat(rows(admin.orgId())).isZero();
        assertThat(rows(other.orgId())).isZero();
    }

    @Test
    void grantingMakesNoSeatOrBillingDecision() { // PAGE-017
        UserRecord admin = signUpAdmin();
        sync.applySubscription(admin.orgId(), Plan.PAID, 3, "sub_1", clock.instant());
        activeUser(admin, OrgRole.RESPONDER);
        activeUser(admin, OrgRole.RESPONDER);
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        billing.reset();
        assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), incident(), clock.instant())).isEqualTo(GrantResult.GRANTED);
        assertThat(billing.seatRequests).isEmpty();
        assertThat(billing.planRequests).isEmpty();
    }

    @Test
    void anUpgradedViewerKeepsTheOpenGrant() { // PAGE-030
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId x = incident();
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant());
        users.changeRole(admin.orgId(), new Actor.UserActor(admin.id()), viewer.id(), OrgRole.RESPONDER, false);
        assertThat(canAct(viewer, x)).isTrue();
        assertThat(jdbc.sql("select status from paged_grant where user_id = ?").params(viewer.id().value()).query(String.class).single())
                .isEqualTo("OPEN");
    }

    @Test
    void anAdminNotifierFailureNeverBlocksTheGrant() { // PAGE-037
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        notifier.failWith(new IllegalStateException("down"));
        IncidentId x = incident();
        assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant())).isEqualTo(GrantResult.GRANTED);
        assertThat(canAct(viewer, x)).isTrue();
    }

    // ------------------------------------------------------------------ provisioning

    @Test
    void anUnknownEmailBecomesOneProvisionalViewerAndGetsOneLink() { // PAGE-012, 015
        UserRecord admin = signUpAdmin();
        String email = uniqueEmail("new");
        IncidentId x = incident();
        events.clear();
        emails.reset();

        UserId id = paged.provisionPagedUser(admin.orgId(), email, "New Person", x);
        UserRecord u = users.get(admin.orgId(), id);
        assertThat(u.role()).isEqualTo(OrgRole.VIEWER);
        assertThat(u.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(u.source()).isEqualTo(UserSource.PAGED_PROVISIONAL);
        assertThat(jdbc.sql("select count(*) from local_credential where user_id = ?").params(id.value()).query(Integer.class).single()).isZero();
        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.get(0).kind()).isEqualTo(FakeAuthEmailSender.Kind.LOGIN_LINK);
        assertThat(emails.sent.get(0).incident()).isEqualTo(x);
        assertThat(events.of(UserCreated.class)).singleElement().satisfies(e -> assertThat(e.source()).isEqualTo(UserSource.PAGED_PROVISIONAL));

        paged.grantPagedParticipation(admin.orgId(), id, x, clock.instant());
        assertThat(canAct(u, x)).isTrue();
        assertThat(canAct(u, incident())).isFalse();
        assertThat(access.can(admin.orgId(), new Actor.UserActor(id), Capability.DECLARE_INCIDENT)).isFalse();
    }

    @Test
    void provisioningTheSameEmailAgainReturnsTheSameUserInAnyCase() { // PAGE-013, 034
        UserRecord admin = signUpAdmin();
        String email = uniqueEmail("again");
        UserId first = paged.provisionPagedUser(admin.orgId(), email, "A", incident());
        events.clear();
        emails.reset();
        assertThat(paged.provisionPagedUser(admin.orgId(), email, "A", incident())).isEqualTo(first);
        assertThat(paged.provisionPagedUser(admin.orgId(), email.toUpperCase(), "A", incident())).isEqualTo(first);
        assertThat(events.of(UserCreated.class)).isEmpty();
        assertThat(emails.sent).isEmpty();
    }

    @Test
    void anExistingMemberIsReturnedWithoutALink() { // PAGE-014
        UserRecord admin = signUpAdmin();
        UserRecord responder = activeUser(admin, OrgRole.RESPONDER);
        emails.reset();
        assertThat(paged.provisionPagedUser(admin.orgId(), responder.email(), "X", incident())).isEqualTo(responder.id());
        assertThat(emails.sent).isEmpty();
        assertThat(users.get(admin.orgId(), responder.id()).role()).isEqualTo(OrgRole.RESPONDER);
    }

    @Test
    void badInputIsRefusedAndNothingIsCreated() { // PAGE-022, 039, 040
        UserRecord admin = signUpAdmin();
        int before = count(admin.orgId());
        assertThatThrownBy(() -> paged.provisionPagedUser(admin.orgId(), "bad", "X", incident())).isInstanceOf(ValidationException.class);
        assertThat(count(admin.orgId())).isEqualTo(before);

        String email = uniqueEmail("nameless");
        UserId id = paged.provisionPagedUser(admin.orgId(), email, "  ", incident());
        assertThat(users.get(admin.orgId(), id).name()).isEqualTo(email.substring(0, email.indexOf('@')));

        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        users.deactivate(admin.orgId(), new Actor.UserActor(admin.id()), viewer.id());
        emails.reset();
        assertThatThrownBy(() -> paged.provisionPagedUser(admin.orgId(), viewer.email(), "X", incident()))
                .isInstanceOf(ConflictException.class);
        assertThat(emails.sent).isEmpty();
        assertThat(users.get(admin.orgId(), viewer.id()).status()).isEqualTo(UserStatus.DEACTIVATED);
    }

    @Test
    void anEmailOfAnotherOrganisationIsNotRevealedOrReused() {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        assertThatThrownBy(() -> paged.provisionPagedUser(admin.orgId(), other.email(), "X", incident()))
                .isInstanceOf(ConflictException.class);
    }

    private int count(OrgId org) {
        return jdbc.sql("select count(*) from app_user where org_id = ?").params(org.value()).query(Integer.class).single();
    }

    // ------------------------------------------------------------------ concurrency

    private <T> List<T> inParallel(int n, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<T>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                fs.add(pool.submit(() -> {
                    go.await();
                    return task.call();
                }));
            }
            go.countDown();
            List<T> out = new ArrayList<>();
            for (Future<T> f : fs) {
                out.add(f.get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void parallelGrantsForTheSamePairAreOneGrant() throws Exception { // PAGE-027
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId x = incident();
        events.clear();
        var results = inParallel(6, () -> paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant()));
        assertThat(results.stream().filter(r -> r == GrantResult.GRANTED)).hasSize(1);
        assertThat(results.stream().filter(r -> r == GrantResult.ALREADY_GRANTED)).hasSize(5);
        assertThat(rows(admin.orgId())).isEqualTo(1);
        assertThat(recorded()).hasSize(1);
    }

    @Test
    void parallelFirstGrantsInAMonthNotifyExactlyOnce() throws Exception { // PAGE-028
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        events.clear();
        notifier.reset();
        var incidents = List.of(incident(), incident(), incident(), incident());
        var queue = new java.util.concurrent.ConcurrentLinkedQueue<>(incidents);
        inParallel(4, () -> paged.grantPagedParticipation(admin.orgId(), viewer.id(), queue.poll(), clock.instant()));
        assertThat(recorded()).hasSize(4);
        assertThat(recorded().stream().filter(SeatlessParticipationRecorded::adminNotified)).hasSize(1);
        assertThat(notifier.sent).hasSize(1);
    }

    @Test
    void parallelProvisioningOfOneEmailIsOneUser() throws Exception { // PAGE-035
        UserRecord admin = signUpAdmin();
        String email = uniqueEmail("race");
        events.clear();
        emails.reset();
        var ids = inParallel(4, () -> paged.provisionPagedUser(admin.orgId(), email, "Race", incident()));
        assertThat(ids.stream().distinct()).hasSize(1);
        assertThat(events.of(UserCreated.class)).hasSize(1);
        assertThat(emails.sent).hasSize(1);
    }

    // ------------------------------------------------------------------ property

    @Test
    void noSeatOrPlanRuleEverClosesAnOpenGrant() { // PAGE-024, SEAT-036
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId x = incident();
        paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant());
        Actor actor = new Actor.UserActor(admin.id());
        Random random = new Random(24);
        List<UserRecord> others = new ArrayList<>();
        Instant t = Instant.parse("2026-12-03T10:00:00Z");

        for (int step = 0; step < 80; step++) {
            try {
                switch (random.nextInt(7)) {
                    case 0 -> others.add(users.invite(admin.orgId(), actor, "P" + step, uniqueEmail("p"),
                            random.nextBoolean() ? OrgRole.RESPONDER : OrgRole.VIEWER, random.nextBoolean()));
                    case 1 -> {
                        if (!others.isEmpty()) {
                            users.changeRole(admin.orgId(), actor, others.get(random.nextInt(others.size())).id(),
                                    OrgRole.values()[random.nextInt(3)], random.nextBoolean());
                        }
                    }
                    case 2 -> {
                        if (!others.isEmpty()) {
                            users.deactivate(admin.orgId(), actor, others.get(random.nextInt(others.size())).id());
                        }
                    }
                    case 3 -> {
                        if (!others.isEmpty()) {
                            users.reactivate(admin.orgId(), actor, others.get(random.nextInt(others.size())).id(), random.nextBoolean());
                        }
                    }
                    case 4 -> sync.applySubscription(admin.orgId(), Plan.PAID, 1 + random.nextInt(8), "sub", t = t.plusSeconds(1));
                    case 5 -> sync.applySubscription(admin.orgId(), Plan.FREE, null, "sub", t = t.plusSeconds(1));
                    default -> plans.requestDowngrade(admin.orgId(), Plan.FREE);
                }
            } catch (RuntimeException expected) {
                // seat limits, state errors and so on are the rules working; the grant must survive them all
            }
            assertThat(paged.grantPagedParticipation(admin.orgId(), viewer.id(), x, clock.instant()))
                    .as("step " + step).isEqualTo(GrantResult.ALREADY_GRANTED);
            assertThat(canAct(viewer, x)).as("step " + step).isTrue();
        }
    }

    @Test
    void theEventIsNotAnIncidentTimelineEvent() { // EVT-015
        assertThat(IncidentEvent.class.isAssignableFrom(SeatlessParticipationRecorded.class)).isFalse();
    }
}
