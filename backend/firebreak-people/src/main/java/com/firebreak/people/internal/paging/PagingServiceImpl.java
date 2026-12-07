package com.firebreak.people.internal.paging;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageReason;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.PagingService;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.api.TargetType;
import com.firebreak.people.api.events.PageCancelled;
import com.firebreak.people.api.events.PageTriggered;
import com.firebreak.people.api.spi.ExternalResponder;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.port.CatalogPort;
import com.firebreak.people.internal.port.DirectoryPort;
import com.firebreak.people.internal.port.IncidentPort;
import com.firebreak.people.internal.settings.PeopleSettingsServiceImpl;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * Paging (FR-PPL-04). A page is stored TRIGGERED and then dispatched on the paging executor (NFR-04: within 10 s); the call
 * waits for the dispatch up to the configured time so the answer normally already shows DISPATCHED. Manual pages are never
 * de-duplicated (two requests are two pages); only the declaration page is idempotent, by its declaration key.
 */
@Service
public class PagingServiceImpl implements PagingService {

    private static final Logger LOG = LoggerFactory.getLogger(PagingServiceImpl.class);
    private static final Set<PageChannel> DIRECT = Set.of(PageChannel.PUSH, PageChannel.SLACK, PageChannel.SMS, PageChannel.VOICE);

    private final PageRepository repo;
    private final PageDispatcher dispatcher;
    private final AckService acks;
    private final PeopleSettingsServiceImpl settings;
    private final CatalogPort catalog;
    private final DirectoryPort directory;
    private final IncidentPort incidents;
    private final Caller caller;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final Executor executor;
    private final Duration dispatchWait;
    private final Clock clock;

    public PagingServiceImpl(PageRepository repo, PageDispatcher dispatcher, AckService acks, PeopleSettingsServiceImpl settings, CatalogPort catalog,
            DirectoryPort directory, IncidentPort incidents, Caller caller, UnitOfWork uow, AuditRecorder audit,
            @Qualifier("pagingExecutor") Executor executor, @Value("${firebreak.people.dispatch-wait:PT10S}") Duration dispatchWait, Clock clock) {
        this.repo = repo;
        this.dispatcher = dispatcher;
        this.acks = acks;
        this.settings = settings;
        this.catalog = catalog;
        this.directory = directory;
        this.incidents = incidents;
        this.caller = caller;
        this.uow = uow;
        this.audit = audit;
        this.executor = executor;
        this.dispatchWait = dispatchWait;
        this.clock = clock;
    }

    // ---- paging

    @Override
    public PageView page(IncidentId incident, PageTarget target, PageOptions options) {
        OrgId org = caller.org();
        Actor actor = caller.actor();
        IncidentPort.IncidentInfo info = incidents.incident(incident).orElseThrow(() -> new NotFoundException("Incident not found"));
        incidents.requireEdit(incident);
        if (info.ended()) {
            throw new ConflictException("The incident has ended");
        }
        PageOptions opts = options == null ? PageOptions.none() : options;
        validateTarget(org, target);
        validateMessage(opts.message());
        PeopleSettings s = settings.current(org);
        List<PageChannel> order = channelsOf(opts.channels(), s);
        PageRow row = create(org, actor, info, target, PageReason.MANUAL, opts.message(), order, s.directAckTimeout(), null);
        dispatchAndWait(row.id());
        return view(repo.find(row.id()).orElse(row));
    }

    /**
     * The one page of a declaration (FR-DEC-04): created once per incident and target, however often the event is redelivered.
     * Runs without a request, so the facts of the incident come from the event, and does not wait for the dispatch.
     */
    public Optional<PageId> triggerDeclarationPage(OrgId org, IncidentPort.IncidentInfo facts, PageTarget target, Actor actor) {
        String key = facts.id().value() + ":" + target.type() + ":" + target.id();
        if (repo.findByDeclarationKey(key).isPresent()) {
            return Optional.empty();
        }
        PeopleSettings s = settings.current(org);
        PageRow row;
        try {
            row = create(org, actor, facts, target, PageReason.DECLARATION, null, s.defaultDirectChannels(), s.directAckTimeout(), key);
        } catch (DuplicateKeyException e) {
            return Optional.empty();
        }
        executor.execute(() -> dispatcher.dispatch(row.id()));
        return Optional.of(row.id());
    }

    private PageRow create(OrgId org, Actor actor, IncidentPort.IncidentInfo info, PageTarget target, PageReason reason, String message,
            List<PageChannel> order, Duration ackTimeout, String declarationKey) {
        Instant now = clock.instant();
        PageId id = new PageId(UUID.randomUUID());
        // the title and a custom message never go with a page of a restricted incident (FR-DEC-07)
        PageRow row = new PageRow(id, org, info.id(), target.type(), target.id(), null, reason, info.number(), info.restricted() ? null : info.title(),
                info.severity(), info.restricted(), info.restricted() ? null : message, actor, now, null, null, null, PageState.TRIGGERED, false, null, null,
                null, null, null, order, ackTimeout, null, declarationKey);
        uow.run(out -> {
            repo.insert(row);
            out.add(new PageTriggered(UUID.randomUUID(), org, now, info.id(), actor, id, target.type(), target.id(), null, reason));
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("incident", info.id().value().toString());
            after.put("targetType", target.type().name());
            after.put("targetId", target.id().toString());
            after.put("reason", reason.name());
            after.put("channels", order.stream().map(Enum::name).toList());
            audit.record(out, org, actor, AuditRecorder.PAGE, id.value(), AuditEvent.Action.CREATED, null, after);
            return null;
        });
        return row;
    }

    private void dispatchAndWait(PageId id) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        executor.execute(() -> {
            try {
                dispatcher.dispatch(id);
            } finally {
                done.complete(null);
            }
        });
        try {
            done.get(dispatchWait.toNanos(), TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            LOG.debug("Page {} is still being dispatched", id.value());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException e) {
            LOG.warn("Dispatch of page {} failed", id.value(), e.getCause());
        }
    }

    private void validateTarget(OrgId org, PageTarget target) {
        boolean ok;
        switch (target.type()) {
            case PERSON -> {
                var user = directory.user(org, new UserId(target.id()));
                if (user.isPresent() && !user.get().active()) {
                    throw new ValidationException("Request is invalid", List.of("targetId: the person is deactivated"));
                }
                ok = user.isPresent();
            }
            case TEAM -> ok = directory.teamExists(org, new TeamId(target.id()));
            case SERVICE -> ok = catalog.service(org, new ServiceId(target.id())).isPresent();
            default -> ok = false;
        }
        if (!ok) {
            throw new ValidationException("Request is invalid", List.of("targetId: unknown " + target.type().name().toLowerCase()));
        }
    }

    private static void validateMessage(String message) {
        if (message != null && message.codePointCount(0, message.length()) > PageMessageFactory.MAX_MESSAGE_CODE_POINTS) {
            throw new ValidationException("Request is invalid", List.of("message: at most " + PageMessageFactory.MAX_MESSAGE_CODE_POINTS + " characters"));
        }
    }

    private static List<PageChannel> channelsOf(List<PageChannel> requested, PeopleSettings s) {
        if (requested == null) {
            return s.defaultDirectChannels();
        }
        if (requested.isEmpty() || requested.stream().anyMatch(c -> c == null || !DIRECT.contains(c)) || requested.stream().distinct().count() != requested.size()) {
            throw new ValidationException("Request is invalid", List.of("channels: use each of PUSH, SLACK, SMS, VOICE at most once"));
        }
        return List.copyOf(requested);
    }

    // ---- cancel and list

    @Override
    public void cancel(PageId page) {
        PageRow p = repo.find(page).filter(r -> r.org().equals(caller.org())).orElseThrow(() -> new NotFoundException("Page not found"));
        incidents.requireEdit(p.incident());
        if (!end(p, "Cancelled", caller.actor())) {
            throw new ConflictException("The page is already " + repo.find(page).map(r -> r.state().name().toLowerCase()).orElse("ended"));
        }
    }

    /** Cancels every open page of an ended incident (END-001): TRIGGERED and DISPATCHED ones. */
    public int cancelOpenPages(OrgId org, IncidentId incident, String reason, Actor actor) {
        int n = 0;
        for (PageRow p : repo.openByIncident(incident)) {
            if (p.org().equals(org) && end(p, reason, actor)) {
                n++;
            }
        }
        return n;
    }

    private boolean end(PageRow p, String reason, Actor actor) {
        Instant now = clock.instant();
        boolean ended = uow.run(out -> {
            if (!repo.end(p.id(), PageState.CANCELLED, now, reason)) {
                return false;
            }
            out.add(new PageCancelled(UUID.randomUUID(), p.org(), now, p.incident(), actor, p.id(), reason));
            audit.record(out, p.org(), actor, AuditRecorder.PAGE, p.id().value(), AuditEvent.Action.UPDATED, Map.of("state", p.state().name()),
                    Map.of("state", "CANCELLED", "reason", reason));
            return true;
        });
        if (ended && p.tool() != null) {
            dispatcher.resolveInTool(repo.find(p.id()).orElse(p));
        }
        return ended;
    }

    @Override
    public List<PageView> list(IncidentId incident) {
        incidents.requireView(incident);
        return repo.byIncident(incident).stream().filter(r -> r.org().equals(caller.org())).map(this::view).toList();
    }

    // ---- acknowledgements and provider callbacks

    @Override
    public PageView acknowledge(PageId page, UserId user, AckSource source) {
        return view(acks.acknowledge(page, user, source));
    }

    @Override
    public void recordProviderAck(OrgId org, OnCallTool tool, String providerRef, ExternalResponder who, Instant at) {
        acks.recordProviderAck(org, tool, providerRef, who, at);
    }

    @Override
    public void recordDeliveryStatus(PageId page, PageChannel channel, DeliveryStatus status, String error) {
        dispatcher.deliveryStatus(page, channel, status, error);
    }

    /** The page of an id for the caller's organisation, as stored (controllers check the incident). */
    public Optional<PageRow> find(PageId id) {
        return repo.find(id).filter(r -> !caller.present() || r.org().equals(caller.org()));
    }

    PageView view(PageRow r) {
        return new PageView(r.id(), r.incident(), r.targetType(), r.targetId(), r.route(), r.reason(), r.state(), repo.recipients(r.id()),
                repo.deliveries(r.id()), r.tool(), r.providerRef(), r.severity(), r.fallback(), r.triggeredAt(), r.dispatchedAt(), r.ackedBy(), r.ackedAt(),
                r.ackSource(), r.endedAt(), r.endReason());
    }

    public PageView viewOf(PageRow r) {
        return view(r);
    }
}
