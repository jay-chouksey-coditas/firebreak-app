package com.firebreak.incident.support;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.common.Actor;
import com.firebreak.common.OrgId;
import com.firebreak.common.RequestContext;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.DeclareIncident;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.SeverityView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.internal.listeners.OrganisationSeeder;
import com.firebreak.incident.internal.persistence.AlertRepository;
import com.firebreak.incident.internal.persistence.IncidentRepository;
import com.firebreak.incident.internal.persistence.MemberRepository;
import com.firebreak.incident.internal.persistence.SeverityRepository;
import com.firebreak.incident.internal.persistence.TypeRepository;
import com.firebreak.incident.internal.service.AuditRecorder;
import com.firebreak.incident.internal.service.Caller;
import com.firebreak.incident.internal.service.IncidentAccessImpl;
import com.firebreak.incident.internal.service.IncidentAuditVisibilityFilter;
import com.firebreak.incident.internal.service.IncidentDeclarationServiceImpl;
import com.firebreak.incident.internal.service.IncidentGate;
import com.firebreak.incident.internal.service.IncidentLifecycleServiceImpl;
import com.firebreak.incident.internal.service.IncidentLinkServiceImpl;
import com.firebreak.incident.internal.service.IncidentMembershipServiceImpl;
import com.firebreak.incident.internal.service.IncidentQueryServiceImpl;
import com.firebreak.incident.internal.service.IncidentTypeServiceImpl;
import com.firebreak.incident.internal.service.IncidentViews;
import com.firebreak.incident.internal.service.References;
import com.firebreak.incident.internal.service.SeverityServiceImpl;
import com.firebreak.incident.internal.service.TriageServiceImpl;
import com.firebreak.incident.internal.service.UnitOfWork;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Wires the incident services over a fresh H2 (PostgreSQL mode) database with fake admin and catalog ports. */
public class IncidentFixture {

    public static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    public final OrgId orgA = new OrgId(UUID.randomUUID());
    public final OrgId orgB = new OrgId(UUID.randomUUID());
    public final UserId adminId = new UserId(UUID.randomUUID());
    public final UserId responderId = new UserId(UUID.randomUUID());
    public final UserId responder2Id = new UserId(UUID.randomUUID());
    public final UserId viewerId = new UserId(UUID.randomUUID());
    public final UserId outsiderId = new UserId(UUID.randomUUID());

    public final DataSource dataSource;
    public final JdbcClient jdbc;
    public final MutableClock clock = new MutableClock(T0);
    public final RecordingPublisher events = new RecordingPublisher();
    public final FakeAccessPolicy policy = new FakeAccessPolicy();
    public final FakeDirectory directory = new FakeDirectory();
    public final FakeCatalog fakeCatalog = new FakeCatalog();
    public final JsonMapper json = JsonMapper.builder().build();
    public final TransactionTemplate tx;

    public final SeverityRepository severityRepo;
    public final TypeRepository typeRepo;
    public final IncidentRepository incidentRepo;
    public final MemberRepository memberRepo;
    public final AlertRepository alertRepo;

    public volatile Actor current;
    public volatile OrgId currentOrg;

    public final SeverityServiceImpl severities;
    public final IncidentTypeServiceImpl types;
    public final IncidentDeclarationServiceImpl declaration;
    public final IncidentQueryServiceImpl query;
    public final IncidentLifecycleServiceImpl lifecycle;
    public final IncidentLinkServiceImpl links;
    public final IncidentMembershipServiceImpl membership;
    public final TriageServiceImpl triage;
    public final IncidentAccessImpl access;
    public final IncidentAuditVisibilityFilter auditFilter;
    public final OrganisationSeeder seeder;

    public SeverityView sev1;
    public SeverityView sev3;
    public IncidentTypeView typeOutage;
    public IncidentTypeView typeSecurity;
    public ServiceId svc1;
    public ServiceId svc2;

    public IncidentFixture() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:incident-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000", "sa", "");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration/incident").load().migrate();
        dataSource = ds;
        jdbc = JdbcClient.create(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        severityRepo = new SeverityRepository(jdbc, json);
        typeRepo = new TypeRepository(jdbc);
        incidentRepo = new IncidentRepository(jdbc);
        memberRepo = new MemberRepository(jdbc);
        alertRepo = new AlertRepository(jdbc, json);

        RequestContext ctx = new RequestContext() {
            @Override
            public OrgId orgId() {
                return currentOrg;
            }

            @Override
            public Actor actor() {
                return current;
            }
        };
        Caller caller = new Caller(new ObjectProvider<RequestContext>() {
            @Override
            public RequestContext getObject() {
                return ctx;
            }

            @Override
            public RequestContext getObject(Object... args) {
                return ctx;
            }

            @Override
            public RequestContext getIfAvailable() {
                return ctx;
            }

            @Override
            public RequestContext getIfUnique() {
                return ctx;
            }
        });
        UnitOfWork uow = new UnitOfWork(tx, events);
        AuditRecorder audit = new AuditRecorder(clock, json);
        access = new IncidentAccessImpl(incidentRepo, memberRepo, policy, caller);
        IncidentGate gate = new IncidentGate(incidentRepo, access, caller);
        IncidentViews views = new IncidentViews(incidentRepo);
        References refs = new References(severityRepo, typeRepo, fakeCatalog.catalog());
        severities = new SeverityServiceImpl(severityRepo, policy, caller, uow, audit, clock);
        types = new IncidentTypeServiceImpl(typeRepo, severityRepo, policy, caller, uow, audit, clock);
        declaration = new IncidentDeclarationServiceImpl(incidentRepo, memberRepo, refs, views, policy, directory, caller, uow, audit, clock);
        query = new IncidentQueryServiceImpl(incidentRepo, alertRepo, gate, access, views, policy, caller);
        lifecycle = new IncidentLifecycleServiceImpl(incidentRepo, severityRepo, alertRepo, gate, views, refs, caller, uow, audit, clock);
        links = new IncidentLinkServiceImpl(incidentRepo, gate, caller, uow, audit);
        membership = new IncidentMembershipServiceImpl(incidentRepo, memberRepo, gate, access, directory, caller, uow, audit, clock);
        triage = new TriageServiceImpl(incidentRepo, alertRepo, memberRepo, gate, views, refs, policy, directory, caller, uow, audit, clock);
        auditFilter = new IncidentAuditVisibilityFilter(incidentRepo, memberRepo);
        seeder = new OrganisationSeeder(severityRepo, typeRepo, tx, clock);

        for (OrgId org : List.of(orgA, orgB)) {
            policy.role(org, adminId, OrgRole.ADMIN);
            directory.addUser(org, adminId, OrgRole.ADMIN);
        }
        policy.role(orgA, responderId, OrgRole.RESPONDER);
        policy.role(orgA, responder2Id, OrgRole.RESPONDER);
        policy.role(orgA, viewerId, OrgRole.VIEWER);
        directory.addUser(orgA, responderId, OrgRole.RESPONDER);
        directory.addUser(orgA, responder2Id, OrgRole.RESPONDER);
        directory.addUser(orgA, viewerId, OrgRole.VIEWER);
        seeder.seed(orgA);
        seeder.seed(orgB);
        svc1 = fakeCatalog.add(orgA);
        svc2 = fakeCatalog.add(orgA);
        asAdmin();
        sev1 = severities.list(false).stream().filter(s -> s.key().equals("SEV1")).findFirst().orElseThrow();
        sev3 = severities.list(false).stream().filter(s -> s.key().equals("SEV3")).findFirst().orElseThrow();
        typeOutage = types.list(false).stream().filter(t -> t.name().equals("Outage")).findFirst().orElseThrow();
        typeSecurity = types.list(false).stream().filter(t -> t.defaultVisibility() == Visibility.RESTRICTED).findFirst().orElseThrow();
    }

    public void as(OrgId org, UserId user) {
        currentOrg = org;
        current = new Actor.UserActor(user);
    }

    public void as(UserId user) {
        as(orgA, user);
    }

    public void asAdmin() {
        as(adminId);
    }

    public void asResponder() {
        as(responderId);
    }

    public DeclareIncident declare(String title, SeverityView sev, IncidentTypeView type, Visibility vis) {
        return new DeclareIncident(title, sev.id(), type.id(), Set.of(svc1), vis, null, null, null, null);
    }

    public IncidentView declareStandard(String title) {
        asResponder();
        return declaration.declare(declare(title, sev3, typeOutage, Visibility.STANDARD));
    }
}
