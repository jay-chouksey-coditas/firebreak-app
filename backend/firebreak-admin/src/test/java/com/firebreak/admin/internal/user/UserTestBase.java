package com.firebreak.admin.internal.user;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.UserSource;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.internal.org.OrgRepository;
import com.firebreak.admin.internal.org.OrgService;
import com.firebreak.admin.support.DatabaseIT;
import com.firebreak.admin.support.FakeAuthEmailSender;
import com.firebreak.admin.support.FakeBillingProvider;
import com.firebreak.admin.support.MutableClock;
import com.firebreak.admin.support.RecordingPublisher;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Wires the user and seat services over a fresh database and seeds organisations in the shapes the tests need. */
abstract class UserTestBase extends DatabaseIT {

    static final Actor SYSTEM = new Actor.SystemActor("test");
    static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    MutableClock clock;
    RecordingPublisher events;
    FakeAuthEmailSender emails;
    FakeBillingProvider billing;
    OrgService orgService;
    UserRepository repo;
    UserService service;
    TeamRepository teamRepo;
    TeamService teams;
    DirectoryImpl directory;
    private final AtomicInteger counter = new AtomicInteger();

    @BeforeEach
    void wire() {
        clock = new MutableClock(T0);
        events = new RecordingPublisher();
        emails = new FakeAuthEmailSender();
        billing = new FakeBillingProvider();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var json = JsonMapper.builder().build();
        orgService = new OrgService(new OrgRepository(jdbc), tx, events, clock, json);
        repo = new UserRepository(jdbc);
        teamRepo = new TeamRepository(jdbc);
        service = new UserService(repo, teamRepo, orgService, tx, events, clock, json, emails, billing,
                (org, user) -> java.net.URI.create("https://app.test/accept?u=" + user.value()));
        teams = new TeamService(teamRepo, repo, orgService, tx, events, clock, json);
        directory = new DirectoryImpl(repo, teamRepo);
    }

    /** An organisation with the given plan and ACTIVE users: {@code admins} Admins, {@code responders}, {@code viewers}. */
    OrgId org(Plan plan, Integer purchased, int admins, int responders, int viewers) {
        OrgId org = orgService.create("Org " + counter.incrementAndGet(), SYSTEM).id();
        jdbc.sql("update organisation set plan = ?, purchased_seats = ? where id = ?")
                .params(plan.name(), purchased, org.value()).update();
        for (int i = 0; i < admins; i++) {
            raw(org, OrgRole.ADMIN, UserStatus.ACTIVE);
        }
        for (int i = 0; i < responders; i++) {
            raw(org, OrgRole.RESPONDER, UserStatus.ACTIVE);
        }
        for (int i = 0; i < viewers; i++) {
            raw(org, OrgRole.VIEWER, UserStatus.ACTIVE);
        }
        events.clear();
        return org;
    }

    OrgId free(int admins, int responders, int viewers) {
        return org(Plan.FREE, null, admins, responders, viewers);
    }

    /** Inserts a user directly, with a seat if its role and status hold one. Bypasses the seat rules on purpose. */
    UserRecord raw(OrgId org, OrgRole role, UserStatus status) {
        return raw(org, role, status, UserSource.MANUAL);
    }

    UserRecord raw(OrgId org, OrgRole role, UserStatus status, UserSource source) {
        int n = counter.incrementAndGet();
        clock.advance(Duration.ofMillis(1));
        UserRecord u = new UserRecord(new UserId(UUID.randomUUID()), org, "User " + n, "user" + n + "@acme.io", role,
                status, source, null, clock.instant(), List.of(), Map.of());
        repo.insert(u);
        if (status == UserStatus.ACTIVE || status == UserStatus.INVITED) {
            repo.openSeat(org, u.id(), role, clock.instant());
        }
        return u;
    }

    int used(OrgId org) {
        return service.seats(org).used();
    }

    UserRecord reload(UserRecord u) {
        return service.get(u.orgId(), u.id());
    }
}
