package com.firebreak.admin.internal.org;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.OrgSettings;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.RetentionPolicy;
import com.firebreak.admin.api.events.OrganisationCreated;
import com.firebreak.admin.api.events.OrganisationSettingsChanged;
import com.firebreak.admin.internal.org.OrgService.SettingsUpdate;
import com.firebreak.admin.support.DatabaseIT;
import com.firebreak.admin.support.MutableClock;
import com.firebreak.admin.support.RecordingPublisher;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class OrgServiceIT extends DatabaseIT {

    private static final Actor ACTOR = new Actor.SystemActor("test");
    private static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    private RecordingPublisher events;
    private OrgService service;
    private OrgSettingsQueryImpl query;
    private OrgRepository repo;

    @BeforeEach
    void setUp() {
        events = new RecordingPublisher();
        repo = new OrgRepository(jdbc);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        service = new OrgService(repo, tx, events, new MutableClock(T0), JsonMapper.builder().build());
        query = new OrgSettingsQueryImpl(repo);
    }

    @Test
    void signUpCreatesAFreeOrgWithDefaults() {
        Organisation o = service.create("Acme", ACTOR);
        assertThat(o.plan()).isEqualTo(Plan.FREE);
        assertThat(o.purchasedSeats()).isNull();
        assertThat(o.retention()).isEqualTo(RetentionPolicy.defaults());
        assertThat(service.get(o.id())).isEqualTo(o);
    }

    @Test
    void signUpPublishesCreationEventAndAudit() {
        Organisation o = service.create("Acme", ACTOR);
        assertThat(events.of(OrganisationCreated.class)).singleElement()
                .satisfies(e -> {
                    assertThat(e.orgId()).isEqualTo(o.id());
                    assertThat(e.name()).isEqualTo("Acme");
                    assertThat(e.plan()).isEqualTo(Plan.FREE);
                });
        assertThat(events.of(AuditEvent.class)).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditEvent.Action.CREATED);
            assertThat(a.entityType()).isEqualTo("Organisation");
            assertThat(a.before()).isNull();
        });
    }

    @Test
    void blankNameIsRejectedAndNothingIsStoredOrPublished() {
        assertThatThrownBy(() -> service.create("   ", ACTOR)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.create(null, ACTOR)).isInstanceOf(ValidationException.class);
        assertThat(repo.allIds()).isEmpty();
        assertThat(events.all()).isEmpty();
    }

    @Test
    void unicodeNameRoundTripsNormalised() {
        String nfd = "Équipe 火 🔥"; // decomposed é
        Organisation o = service.create(nfd, ACTOR);
        assertThat(service.get(o.id()).name()).isEqualTo("Équipe 火 🔥");
    }

    @Test
    void nameLengthLimit() {
        assertThat(service.create("x".repeat(OrgService.MAX_NAME_LENGTH), ACTOR).name()).hasSize(100);
        assertThatThrownBy(() -> service.create("x".repeat(OrgService.MAX_NAME_LENGTH + 1), ACTOR))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void adminRenamesTheOrgWithEventAndBeforeAfterAudit() {
        Organisation o = service.create("Acme", ACTOR);
        events.clear();
        service.update(o.id(), ACTOR, new SettingsUpdate("Acme Ops", null));
        assertThat(service.get(o.id()).name()).isEqualTo("Acme Ops");
        assertThat(events.of(OrganisationSettingsChanged.class)).singleElement()
                .satisfies(e -> assertThat(e.changedFields()).containsExactly("name"));
        assertThat(events.of(AuditEvent.class)).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo(AuditEvent.Action.UPDATED);
            assertThat(a.before()).contains("\"name\":\"Acme\"");
            assertThat(a.after()).contains("\"name\":\"Acme Ops\"");
        });
    }

    @Test
    void changingTimezoneIsVisibleToOtherModules() {
        Organisation o = service.create("Acme", ACTOR);
        events.clear();
        service.update(o.id(), ACTOR, new SettingsUpdate(null, "Europe/Berlin"));
        assertThat(query.settings(o.id()).timeZone()).isEqualTo(ZoneId.of("Europe/Berlin"));
        assertThat(events.of(OrganisationSettingsChanged.class)).singleElement()
                .satisfies(e -> assertThat(e.changedFields()).containsExactly("timezone"));
    }

    @Test
    void workingDaysAreAlwaysMondayToFriday() {
        Organisation o = service.create("Acme", ACTOR);
        service.update(o.id(), ACTOR, new SettingsUpdate(null, "Asia/Tokyo"));
        assertThat(query.settings(o.id()).workingDays()).isEqualTo(OrgSettings.MON_FRI)
                .containsExactlyInAnyOrder(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                        DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);
    }

    @Test
    void invalidInputLeavesTheOrgUnchanged() {
        Organisation o = service.create("Acme", ACTOR);
        events.clear();
        assertThatThrownBy(() -> service.update(o.id(), ACTOR, new SettingsUpdate("", null)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.update(o.id(), ACTOR, new SettingsUpdate(null, "Mars/Olympus")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.update(o.id(), ACTOR, new SettingsUpdate(null, "+02:00")))
                .isInstanceOf(ValidationException.class);
        assertThat(service.get(o.id())).isEqualTo(o);
        assertThat(events.all()).isEmpty();
    }

    @Test
    void anUpdateWithNoEffectiveChangePublishesNothing() {
        Organisation o = service.create("Acme", ACTOR);
        events.clear();
        service.update(o.id(), ACTOR, new SettingsUpdate("Acme", "UTC"));
        service.update(o.id(), ACTOR, new SettingsUpdate(null, null));
        assertThat(events.all()).isEmpty();
    }

    @Test
    void organisationsAreIsolated() {
        Organisation a = service.create("A", ACTOR);
        Organisation b = service.create("B", ACTOR);
        service.update(a.id(), ACTOR, new SettingsUpdate("A2", "Europe/Paris"));
        assertThat(service.get(b.id()).name()).isEqualTo("B");
        assertThat(query.settings(b.id()).timeZone()).isEqualTo(ZoneId.of("UTC"));
    }

    @Test
    void unknownOrgIsNotFound() {
        OrgId unknown = new OrgId(UUID.randomUUID());
        assertThatThrownBy(() -> service.get(unknown)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.update(unknown, ACTOR, new SettingsUpdate("x", null)))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> query.settings(unknown)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void orgTableHasNoRegionOrWorkingDaysColumn() {
        var columns = jdbc.sql("select column_name from information_schema.columns where table_name = 'organisation'")
                .query(String.class).list();
        assertThat(columns).doesNotContain("region", "working_days");
    }

    @Test
    void settingsRecordRejectsNothingButMonFriIsFixed() {
        assertThat(Set.copyOf(OrgSettings.MON_FRI)).hasSize(5);
    }
}
