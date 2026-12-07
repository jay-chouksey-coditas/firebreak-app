package com.firebreak.people.testsupport;

import com.firebreak.common.RequestContext;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.assignment.RoleAssignmentRepository;
import com.firebreak.people.internal.assignment.RoleAssignmentServiceImpl;
import com.firebreak.people.internal.participant.ParticipantRepository;
import com.firebreak.people.internal.participant.ParticipantServiceImpl;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.spi.DirectPageChannel;
import com.firebreak.people.api.spi.OnCallProvider;
import com.firebreak.people.internal.SpiTimeouts;
import com.firebreak.people.internal.oncall.OnCallCache;
import com.firebreak.people.internal.oncall.OnCallServiceImpl;
import com.firebreak.people.internal.role.RoleDefinitionRepository;
import com.firebreak.people.internal.settings.PeopleSettingsRepository;
import com.firebreak.people.internal.settings.PeopleSettingsServiceImpl;
import com.firebreak.people.internal.role.RoleDefinitionServiceImpl;
import com.firebreak.people.internal.paging.AckService;
import com.firebreak.people.internal.paging.AckTokenService;
import com.firebreak.people.internal.paging.PageDispatcher;
import com.firebreak.people.internal.paging.PageEscalationSweeper;
import com.firebreak.people.internal.paging.PageMessageFactory;
import com.firebreak.people.internal.paging.PageRepository;
import com.firebreak.people.internal.paging.PagingMetrics;
import com.firebreak.people.internal.paging.PagingServiceImpl;
import com.firebreak.people.api.PageRoute;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Wires the people services over a fresh H2 (PostgreSQL mode) database with fake upstream ports. */
public class PeopleFixture {

    public static final Instant T0 = Instant.parse("2026-12-04T10:00:00Z");

    public final Fixtures.World w = Fixtures.world();
    public final DataSource dataSource;
    public final JdbcClient jdbc;
    public final TransactionTemplate tx;
    public final MutableClock clock = new MutableClock(T0);
    public final RecordingEvents events = new RecordingEvents();
    public final JsonMapper json = JsonMapper.builder().build();
    public final Caller caller;
    public final UnitOfWork uow;
    public final AuditRecorder audit;

    public final RoleDefinitionRepository roleRepo;
    public final RoleDefinitionServiceImpl roles;
    public final ParticipantRepository participantRepo;
    public final ParticipantServiceImpl participants;
    public final RoleAssignmentRepository assignmentRepo;
    public final RoleAssignmentServiceImpl assignments;
    public final PeopleSettingsRepository settingsRepo;
    public final PeopleSettingsServiceImpl settings;
    public final StubOnCallProvider pagerduty = new StubOnCallProvider(OnCallTool.PAGERDUTY);
    public final StubOnCallProvider opsgenie = new StubOnCallProvider(OnCallTool.OPSGENIE);
    public final StubOnCallProvider grafana = new StubOnCallProvider(OnCallTool.GRAFANA_ONCALL);
    public final StubDirectPageChannel push = new StubDirectPageChannel(PageChannel.PUSH);
    public final StubDirectPageChannel slack = new StubDirectPageChannel(PageChannel.SLACK);
    public final StubDirectPageChannel sms = new StubDirectPageChannel(PageChannel.SMS);
    public final StubDirectPageChannel voice = new StubDirectPageChannel(PageChannel.VOICE);
    /** Scaled down from the 3 s of production so timeout tests stay fast; the real value is checked in PagingNonFunctionalTest. */
    public final SpiTimeouts timeouts = new SpiTimeouts(java.time.Duration.ofMillis(300));
    public final OnCallCache onCallCache;
    public final OnCallServiceImpl oncall;

    public record Dispatch(PageRoute route, boolean fallback, java.time.Duration latency) {
    }

    public final ToggleExecutor executor = new ToggleExecutor();
    public final List<Dispatch> dispatches = new CopyOnWriteArrayList<>();
    public final PageRepository pageRepo;
    public final AckTokenService tokens;
    public final AckService acks;
    public final PageDispatcher dispatcher;
    public final PagingServiceImpl paging;
    public final PageEscalationSweeper sweeper;
    public final com.firebreak.people.internal.declaration.ProcessedEventLog processed;
    public final com.firebreak.people.internal.declaration.DeclarationHandler declaration;
    public final com.firebreak.people.internal.declaration.IncidentEndHandler ended;

    public PeopleFixture() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:people-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=30000", "sa", "");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration/people").load().migrate();
        dataSource = ds;
        jdbc = JdbcClient.create(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var beans = new StaticListableBeanFactory(Map.of("ctx", w.ctx));
        caller = new Caller(beans.getBeanProvider(RequestContext.class));
        uow = new UnitOfWork(tx, events);
        audit = new AuditRecorder(clock, json);
        roleRepo = new RoleDefinitionRepository(jdbc);
        roles = new RoleDefinitionServiceImpl(roleRepo, w.access, caller, uow, audit, clock);
        participantRepo = new ParticipantRepository(jdbc);
        participants = new ParticipantServiceImpl(participantRepo, w.incidents, w.directory, w.access, caller, uow, clock);
        assignmentRepo = new RoleAssignmentRepository(jdbc);
        assignments = new RoleAssignmentServiceImpl(assignmentRepo, roles, participants, w.incidents, w.directory, w.access, caller, uow, audit, clock);
        settingsRepo = new PeopleSettingsRepository(jdbc);
        settings = new PeopleSettingsServiceImpl(settingsRepo, w.access, caller, uow, audit, clock);
        onCallCache = new OnCallCache(clock);
        var providerBeans = new StaticListableBeanFactory(Map.of("pd", pagerduty, "og", opsgenie, "gr", grafana));
        oncall = new OnCallServiceImpl(w.catalog, w.directory, w.incidents, providerBeans.getBeanProvider(OnCallProvider.class), onCallCache, timeouts,
                caller, clock);
        var channelBeans = new StaticListableBeanFactory(Map.of("push", push, "slack", slack, "sms", sms, "voice", voice));
        pageRepo = new PageRepository(jdbc);
        tokens = new AckTokenService("test-secret", "https://firebreak.test", clock);
        acks = new AckService(pageRepo, uow, audit, w.directory, w.incidents, participants, caller, clock);
        PagingMetrics metrics = (route, fallback, latency) -> dispatches.add(new Dispatch(route, fallback, latency));
        dispatcher = new PageDispatcher(pageRepo, uow, audit, w.catalog, w.directory, w.incidents, w.paged, oncall,
                providerBeans.getBeanProvider(OnCallProvider.class), channelBeans.getBeanProvider(DirectPageChannel.class), timeouts, tokens,
                new PageMessageFactory(), metrics, acks, clock);
        paging = new PagingServiceImpl(pageRepo, dispatcher, acks, settings, w.catalog, w.directory, w.incidents, caller, uow, audit, executor,
                java.time.Duration.ofMillis(50), clock);
        sweeper = new PageEscalationSweeper(dispatcher, pageRepo, clock);
        processed = new com.firebreak.people.internal.declaration.ProcessedEventLog(jdbc, clock);
        declaration = new com.firebreak.people.internal.declaration.DeclarationHandler(assignments, paging, processed);
        ended = new com.firebreak.people.internal.declaration.IncidentEndHandler(paging, pageRepo, participants, w.paged, processed);
    }
}
