package com.firebreak.admin.internal.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.common.ConflictException;
import com.firebreak.common.OrgId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class SeatConcurrencyIT extends UserTestBase {

    private <T> List<Object> race(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (Callable<T> t : tasks) {
            futures.add(pool.submit(() -> {
                go.await();
                try {
                    return t.call();
                } catch (ConflictException e) {
                    return e;
                }
            }));
        }
        go.countDown();
        List<Object> out = new ArrayList<>();
        for (Future<Object> f : futures) {
            out.add(f.get());
        }
        pool.shutdown();
        return out;
    }

    @Test
    void twoParallelInvitesAtFourOfFiveAdmitExactlyOne() throws Exception {
        OrgId org = free(1, 3, 0);
        var results = race(List.of(
                () -> service.invite(org, SYSTEM, "A", "a@acme.io", OrgRole.RESPONDER, false),
                () -> service.invite(org, SYSTEM, "B", "b@acme.io", OrgRole.RESPONDER, false)));
        assertThat(results.stream().filter(r -> r instanceof UserRecord)).hasSize(1);
        assertThat(results.stream().filter(r -> r instanceof ConflictException c && c.code().equals("SEAT_LIMIT_FREE"))).hasSize(1);
        assertThat(used(org)).isEqualTo(5);
    }

    @Test
    void manyParallelInvitesNeverExceedTheLimit() throws Exception {
        OrgId org = free(1, 0, 0);
        List<Callable<UserRecord>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String email = "u" + i + "@acme.io";
            tasks.add(() -> service.invite(org, SYSTEM, "U", email, OrgRole.RESPONDER, false));
        }
        var results = race(tasks);
        assertThat(results.stream().filter(r -> r instanceof UserRecord)).hasSize(4);
        assertThat(used(org)).isEqualTo(5);
    }

    @Test
    void twoAdminsDemotingEachOtherInParallelLeaveOneActiveAdmin() throws Exception {
        OrgId org = free(2, 0, 0);
        var admins = service.list(org, null, OrgRole.ADMIN, null, null, null).items();
        var results = race(List.of(
                () -> service.changeRole(org, SYSTEM, admins.get(0).id(), OrgRole.VIEWER, false),
                () -> service.changeRole(org, SYSTEM, admins.get(1).id(), OrgRole.VIEWER, false)));
        assertThat(results.stream().filter(r -> r instanceof UserRecord)).hasSize(1);
        assertThat(results.stream().filter(r -> r instanceof ConflictException c && c.code().equals("LAST_ADMIN"))).hasSize(1);
        assertThat(repo.count(org, UserStatus.ACTIVE, OrgRole.ADMIN)).isEqualTo(1);
    }

    @Test
    void parallelAcknowledgedChangesAreAllAppliedAndAskBillingForGrowingQuantities() throws Exception {
        OrgId org = org(Plan.PAID, 3, 1, 2, 2);
        var viewers = service.list(org, null, OrgRole.VIEWER, null, null, null).items();
        var results = race(List.of(
                () -> service.changeRole(org, SYSTEM, viewers.get(0).id(), OrgRole.RESPONDER, true),
                () -> service.changeRole(org, SYSTEM, viewers.get(1).id(), OrgRole.RESPONDER, true)));
        assertThat(results).allMatch(r -> r instanceof UserRecord);
        assertThat(used(org)).isEqualTo(5);
        assertThat(billing.seatRequests).extracting(r -> r.seats()).containsExactlyInAnyOrder(4, 5);
    }

    @Test
    void parallelSignUpsWithTheSameEmailCreateOneUser() throws Exception {
        var results = race(List.of(
                () -> service.signUp("One", "Alice", "same@acme.io"),
                () -> service.signUp("Two", "Alice", "same@acme.io")));
        assertThat(results.stream().filter(r -> r instanceof UserRecord)).hasSize(1);
        assertThat(jdbc.sql("select count(*) from app_user where email_key = 'same@acme.io'").query(Long.class).single()).isEqualTo(1);
    }
}
