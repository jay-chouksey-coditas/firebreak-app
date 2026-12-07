package com.firebreak.catalog.support;

import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.internal.imports.ImportService;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.service.CatalogAdminService;
import com.firebreak.catalog.internal.service.CatalogAuthorization;
import com.firebreak.catalog.internal.service.OwnerMissingService;
import com.firebreak.catalog.internal.service.ResponderSuggestionsService;
import com.firebreak.catalog.internal.service.ServiceCatalogService;
import com.firebreak.catalog.internal.service.ServiceViews;
import com.firebreak.catalog.internal.service.ServiceWriter;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the catalog services over a fresh in-process H2 database (PostgreSQL mode) with the catalog migrations,
 * fake admin ports and a movable clock. No Spring context, so tests are fast and isolated.
 */
public class CatalogFixture {

    public static final String MIGRATIONS = "classpath:db/migration/catalog";
    public static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    public final OrgId orgA = new OrgId(UUID.randomUUID());
    public final OrgId orgB = new OrgId(UUID.randomUUID());
    public final Actor admin = new Actor.UserActor(new UserId(UUID.randomUUID()));
    public final Actor viewer = new Actor.UserActor(new UserId(UUID.randomUUID()));
    public final UserId responderUser = new UserId(UUID.randomUUID());
    public final Actor responder = new Actor.UserActor(responderUser);

    public final DataSource dataSource;
    public final JdbcClient jdbc;
    public final MutableClock clock = new MutableClock(T0);
    public final RecordingPublisher events = new RecordingPublisher();
    public final FakeAccessPolicy access = new FakeAccessPolicy();
    public final FakeDirectory directory = new FakeDirectory();
    public final JsonMapper json = JsonMapper.builder().build();
    public final TransactionTemplate tx;
    public final ServiceRepository repo;
    public final ServiceViews views;
    public final ServiceWriter writer;
    public final CatalogAuthorization authz;
    public final CatalogAdminService admins;
    public final ServiceCatalogService catalog;
    public final ResponderSuggestionsService suggestions;
    public final OwnerMissingService owners;
    public final ImportService imports;

    public final TeamId teamPay;
    public final TeamId teamPlat;

    public CatalogFixture() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:catalog-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000",
                "sa", "");
        Flyway.configure().dataSource(ds).locations(MIGRATIONS).load().migrate();
        dataSource = ds;
        jdbc = JdbcClient.create(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        repo = new ServiceRepository(jdbc);
        views = new ServiceViews(repo);
        writer = new ServiceWriter(repo, views, directory, clock, json);
        authz = new CatalogAuthorization(access, directory);
        admins = new CatalogAdminService(repo, views, writer, authz, tx, events);
        catalog = new ServiceCatalogService(repo, views);
        suggestions = new ResponderSuggestionsService(repo);
        owners = new OwnerMissingService(repo, views, tx, events, clock, json);
        imports = new ImportService(repo, views, writer, authz, directory, tx, events, clock);
        access.admin(orgA, admin);
        access.admin(orgB, admin);
        access.viewer(orgA, viewer);
        access.responder(orgA, responder);
        teamPay = directory.addTeam(orgA, "payments");
        teamPlat = directory.addTeam(orgA, "platform");
    }

    public ServiceDraft draft(String key, String name, TeamId team) {
        return new ServiceDraft(key, name, team, null, null, List.of());
    }

    public ServiceDraft draft(String key) {
        return draft(key, "Service " + key, teamPay);
    }

    public OnCallReference pagerDuty(String id) {
        return new OnCallReference(OnCallTool.PAGERDUTY, id, null);
    }

    public ServiceView create(String key) {
        return admins.create(orgA, admin, draft(key));
    }

    public ServiceView create(OrgId org, String key, String name, TeamId team) {
        return admins.create(org, admin, draft(key, name, team));
    }

    public ServiceView reload(ServiceView v) {
        return catalog.find(v.orgId(), v.id()).orElseThrow();
    }
}
