package com.firebreak.people.internal.paging;

import com.firebreak.admin.api.ContactMethod;
import com.firebreak.admin.api.ContactMethodType;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageDelivery;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageRecipient;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.TargetType;
import com.firebreak.people.api.events.PageDispatched;
import com.firebreak.people.api.events.PageFailed;
import com.firebreak.people.api.events.PageUnacknowledged;
import com.firebreak.people.api.spi.DeliveryResult;
import com.firebreak.people.api.spi.DeliveryTarget;
import com.firebreak.people.api.spi.DirectPageChannel;
import com.firebreak.people.api.spi.OnCallProvider;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.api.spi.OnCallReferenceNotFoundException;
import com.firebreak.people.api.spi.PageMessage;
import com.firebreak.people.api.spi.ProviderPage;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.Locks;
import com.firebreak.people.internal.SpiTimeouts;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.oncall.OnCallServiceImpl;
import com.firebreak.people.internal.port.CatalogPort;
import com.firebreak.people.internal.port.DirectoryPort;
import com.firebreak.people.internal.port.IncidentPort;
import com.firebreak.people.internal.port.PagedParticipationPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Sends a triggered page out (specs 3.4, NFR-02, NFR-04) and escalates direct pages channel by channel. It runs without a
 * request: the organisation, incident facts and actor come from the stored page. Every SPI call is bounded by the 3 s timeout.
 *
 * <p>Routing: an on-call tool when the target has a connected one; the owning team's escalation contacts otherwise (DIRECT);
 * SMS plus voice to the last known on-call (or the contacts) when the tool times out or fails (FALLBACK_DIRECT). A direct
 * channel that is unavailable is skipped; one that fails sends SMS and voice at once; when those fail too the page FAILED.
 */
@Component
public class PageDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(PageDispatcher.class);
    static final List<PageChannel> FALLBACK_PAIR = List.of(PageChannel.SMS, PageChannel.VOICE);

    /** A person a page goes to; userId is null for a responder known by name only. */
    record Rcpt(UserId userId, String name, String ref) {
    }

    private record Attempt(PageChannel channel, String recipient, DeliveryStatus status, String error) {
        boolean ok() {
            return status == DeliveryStatus.OK;
        }
    }

    private record Plan(PageRoute route, OnCallTool tool, String providerRef, boolean fallback, List<Rcpt> recipients, List<PageChannel> order) {
    }

    private final PageRepository repo;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final CatalogPort catalog;
    private final DirectoryPort directory;
    private final IncidentPort incidents;
    private final PagedParticipationPort paged;
    private final OnCallServiceImpl oncall;
    private final ObjectProvider<OnCallProvider> providers;
    private final ObjectProvider<DirectPageChannel> channels;
    private final SpiTimeouts timeouts;
    private final AckTokenService tokens;
    private final PageMessageFactory messages;
    private final PagingMetrics metrics;
    private final AckService acks;
    private final Clock clock;
    private final Locks locks = new Locks(64);

    public PageDispatcher(PageRepository repo, UnitOfWork uow, AuditRecorder audit, CatalogPort catalog, DirectoryPort directory, IncidentPort incidents,
            PagedParticipationPort paged, OnCallServiceImpl oncall, ObjectProvider<OnCallProvider> providers, ObjectProvider<DirectPageChannel> channels,
            SpiTimeouts timeouts, AckTokenService tokens, PageMessageFactory messages, PagingMetrics metrics, AckService acks, Clock clock) {
        this.acks = acks;
        this.repo = repo;
        this.uow = uow;
        this.audit = audit;
        this.catalog = catalog;
        this.directory = directory;
        this.incidents = incidents;
        this.paged = paged;
        this.oncall = oncall;
        this.providers = providers;
        this.channels = channels;
        this.timeouts = timeouts;
        this.tokens = tokens;
        this.messages = messages;
        this.metrics = metrics;
        this.clock = clock;
    }

    // ---- first dispatch

    /** Picks the route and sends. A page that is no longer TRIGGERED (cancelled in the meantime) is left alone. */
    public void dispatch(PageId id) {
        PageRow p = repo.find(id).orElse(null);
        if (p == null || p.state() != PageState.TRIGGERED) {
            return;
        }
        try {
            run(p);
        } catch (RuntimeException e) {
            LOG.error("Dispatch of page {} failed", id.value(), e);
            finish(p, new Plan(p.route() == null ? PageRoute.DIRECT : p.route(), null, null, false, List.of(), p.channelOrder()), List.of(), false,
                    "Dispatch failed: " + e.getClass().getSimpleName());
        }
    }

    private void run(PageRow p) {
        Plan plan = plan(p);
        List<Attempt> attempts = new ArrayList<>();
        if (plan.route() == PageRoute.ON_CALL_TOOL) {
            finish(p, plan, attempts, true, null);
            return;
        }
        if (plan.recipients().isEmpty()) {
            finish(p, plan, attempts, false, "No recipients to page");
            return;
        }
        PageMessage msg = messages.of(p);
        boolean sent = false;
        boolean fallback = plan.fallback();
        Set<PageChannel> tried = new LinkedHashSet<>();
        if (plan.route() == PageRoute.FALLBACK_DIRECT) {
            for (PageChannel c : plan.order()) {
                sent |= trySend(p, c, plan.recipients(), msg, attempts, tried);
            }
        } else {
            PageChannel first = plan.order().stream().filter(c -> available(c, p.org())).findFirst().orElse(null);
            if (first != null) {
                sent = trySend(p, first, plan.recipients(), msg, attempts, tried);
            }
            if (!sent) {
                fallback = true;
                for (PageChannel c : FALLBACK_PAIR) {
                    if (!tried.contains(c)) {
                        sent |= trySend(p, c, plan.recipients(), msg, attempts, tried);
                    }
                }
            }
        }
        Plan done = new Plan(plan.route(), null, null, fallback, plan.recipients(), plan.route() == PageRoute.FALLBACK_DIRECT ? FALLBACK_PAIR : plan.order());
        finish(p, done, attempts, sent, sent ? null : "No channel could deliver the page");
    }

    private boolean trySend(PageRow p, PageChannel c, List<Rcpt> to, PageMessage msg, List<Attempt> attempts, Set<PageChannel> tried) {
        if (!available(c, p.org())) {
            return false;
        }
        tried.add(c);
        List<Attempt> a = send(p, c, to, msg);
        attempts.addAll(a);
        return a.stream().anyMatch(Attempt::ok);
    }

    private Plan plan(PageRow p) {
        OrgId org = p.org();
        if (p.targetType() == TargetType.PERSON) {
            List<Rcpt> to = directory.user(org, new UserId(p.targetId())).map(u -> List.of(new Rcpt(u.id(), u.name(), u.email()))).orElse(List.of());
            return new Plan(PageRoute.DIRECT, null, null, false, to, p.channelOrder());
        }
        TeamId team;
        OnCallRef ref;
        String targetRef;
        if (p.targetType() == TargetType.SERVICE) {
            ServiceId service = new ServiceId(p.targetId());
            CatalogPort.ServiceRef s = catalog.service(org, service).orElse(null);
            team = s == null ? null : s.owningTeam();
            ref = s == null ? null : s.onCall();
            targetRef = OnCallServiceImpl.serviceRef(service);
        } else {
            team = new TeamId(p.targetId());
            ref = directory.teamOnCallRef(org, team).orElse(null);
            targetRef = OnCallServiceImpl.teamRef(team);
        }
        OnCallProvider provider = ref == null ? null : providers.orderedStream().filter(x -> x.tool() == ref.tool()).findFirst().orElse(null);
        if (provider != null && connected(provider, org)) {
            try {
                ProviderPage page = timeouts.call(() -> provider.trigger(org, ref, messages.of(p)));
                return new Plan(PageRoute.ON_CALL_TOOL, ref.tool(), page.providerRef(), false, toolRecipients(p, page.responders()), p.channelOrder());
            } catch (OnCallReferenceNotFoundException e) {
                return teamDirect(p, team);
            } catch (RuntimeException e) {
                LOG.warn("On-call tool {} failed for page {}: {}", ref.tool(), p.id().value(), e.getClass().getSimpleName());
                List<Rcpt> cached = oncall.lastKnown(org, targetRef).map(a -> toRcpts(a.responders())).orElse(List.of());
                List<Rcpt> to = cached.isEmpty() ? contacts(org, team) : cached;
                return new Plan(PageRoute.FALLBACK_DIRECT, null, null, true, to, FALLBACK_PAIR);
            }
        }
        return teamDirect(p, team);
    }

    private Plan teamDirect(PageRow p, TeamId team) {
        return new Plan(PageRoute.DIRECT, null, null, false, contacts(p.org(), team), p.channelOrder());
    }

    private List<Rcpt> contacts(OrgId org, TeamId team) {
        return toRcpts(oncall.owningTeamResponders(org, team));
    }

    private static List<Rcpt> toRcpts(List<OnCallResponder> responders) {
        return responders.stream().map(r -> new Rcpt(r.userId(), r.name(), r.email())).toList();
    }

    /** Matches tool responders to users by email; unknown emails get a provisional account, name-only responders stay by name. */
    private List<Rcpt> toolRecipients(PageRow p, List<OnCallResponder> responders) {
        List<Rcpt> out = new ArrayList<>();
        for (OnCallResponder r : responders) {
            UserId user = r.userId();
            String email = r.email();
            if (user == null && email != null && !email.isBlank()) {
                user = directory.userByEmail(p.org(), email).map(DirectoryPort.UserRef::id).orElse(null);
                if (user == null) {
                    try {
                        user = paged.provisionPagedUser(p.org(), email, r.name() == null ? email : r.name(), p.incident());
                    } catch (RuntimeException e) {
                        LOG.warn("Could not provision a paged user for page {}: {}", p.id().value(), e.getClass().getSimpleName());
                    }
                }
            }
            out.add(new Rcpt(user, r.name() == null ? email : r.name(), email));
        }
        return out;
    }

    private boolean connected(OnCallProvider provider, OrgId org) {
        try {
            return timeouts.call(() -> provider.isConnected(org));
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- sending

    private DirectPageChannel channel(PageChannel c) {
        return channels.orderedStream().filter(x -> x.channel() == c).findFirst().orElse(null);
    }

    private boolean available(PageChannel c, OrgId org) {
        DirectPageChannel ch = channel(c);
        if (ch == null) {
            return false;
        }
        try {
            return timeouts.call(() -> ch.isAvailable(org));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private List<Attempt> send(PageRow p, PageChannel c, List<Rcpt> to, PageMessage msg) {
        DirectPageChannel ch = channel(c);
        List<Callable<Attempt>> jobs = new ArrayList<>();
        for (Rcpt r : to) {
            jobs.add(() -> deliver(p, ch, c, r, msg));
        }
        List<Attempt> out = new ArrayList<>();
        ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        try {
            for (Future<Attempt> f : pool.invokeAll(jobs)) {
                try {
                    out.add(f.get());
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            pool.shutdown();
        }
        return out;
    }

    private Attempt deliver(PageRow p, DirectPageChannel ch, PageChannel c, Rcpt r, PageMessage msg) {
        String who = r.name() == null ? "" : r.name();
        if (r.userId() == null) {
            return new Attempt(c, who, DeliveryStatus.FAILED, "No Firebreak account for this responder");
        }
        ContactMethod contact = null;
        if (c != PageChannel.PUSH) {
            ContactMethodType type = switch (c) {
                case SMS -> ContactMethodType.PHONE_SMS;
                case VOICE -> ContactMethodType.PHONE_VOICE;
                default -> ContactMethodType.SLACK;
            };
            contact = directory.contactMethods(p.org(), r.userId()).stream().filter(m -> m.type() == type)
                    .sorted((a, b) -> Boolean.compare(b.primary(), a.primary())).findFirst().orElse(null);
            if (contact == null) {
                return new Attempt(c, who, DeliveryStatus.FAILED, "No " + type + " contact method");
            }
        }
        DeliveryTarget target = new DeliveryTarget(r.userId(), r.name(), contact);
        try {
            DeliveryResult res = timeouts.call(() -> ch.deliver(p.org(), target, msg, tokens.link(p.id(), r.userId())));
            return new Attempt(c, who, res.ok() ? DeliveryStatus.OK : DeliveryStatus.FAILED, res.ok() ? null : res.error());
        } catch (RuntimeException e) {
            return new Attempt(c, who, DeliveryStatus.FAILED, e instanceof SpiTimeouts.TimedOut ? "Timed out" : e.getClass().getSimpleName());
        }
    }

    // ---- persisting the outcome

    private void finish(PageRow p, Plan plan, List<Attempt> attempts, boolean success, String failure) {
        Instant now = clock.instant();
        boolean direct = plan.route() != PageRoute.ON_CALL_TOOL;
        PageState to = success ? PageState.DISPATCHED : PageState.FAILED;
        List<PageChannel> tried = attempts.stream().map(Attempt::channel).distinct().toList();
        boolean moved = uow.run(out -> {
            boolean ok = repo.finishDispatch(p.id(), to, plan.route(), plan.tool(), plan.providerRef(), plan.fallback(), success ? now : null,
                    success && direct ? now.plus(p.ackTimeout()) : null, success ? null : now, failure, plan.order());
            if (!ok) {
                return false;
            }
            List<PageRecipient> recipients = plan.recipients().stream().map(r -> new PageRecipient(r.userId(), r.name(), r.ref())).toList();
            repo.addRecipients(p.id(), recipients);
            attempts.forEach(a -> repo.addDelivery(p.id(), a.channel(), a.recipient(), now, a.status(), a.error()));
            if (success) {
                out.add(new PageDispatched(UUID.randomUUID(), p.org(), now, p.incident(), Caller.SYSTEM, p.id(), plan.route(), plan.tool(),
                        direct ? tried : List.of(PageChannel.TOOL), plan.fallback(), Duration.between(p.triggeredAt(), now).toMillis()));
            } else {
                out.add(new PageFailed(UUID.randomUUID(), p.org(), now, p.incident(), Caller.SYSTEM, p.id(), failure));
            }
            Map<String, Object> before = new LinkedHashMap<>();
            before.put("state", p.state().name());
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("state", to.name());
            after.put("route", plan.route().name());
            after.put("fallback", plan.fallback());
            after.put("recipients", recipients.stream().map(r -> r.displayName() == null ? "" : r.displayName()).toList());
            if (failure != null) {
                after.put("reason", failure);
            }
            audit.record(out, p.org(), Caller.SYSTEM, AuditRecorder.PAGE, p.id().value(), AuditEvent.Action.UPDATED, before, after);
            return true;
        });
        if (!moved) {
            return;
        }
        if (success) {
            metrics.dispatched(plan.route(), plan.fallback(), Duration.between(p.triggeredAt(), now));
        }
        for (Rcpt r : plan.recipients()) {
            if (r.userId() != null) {
                makeParticipant(p, r.userId(), now);
            }
        }
        if (success && plan.providerRef() != null) {
            acks.applyPending(repo.find(p.id()).orElse(p));
        }
    }

    /** A paged user is a member of the incident and, without a seat, has seatless access to it (FR-ADM-06, A1, A2). */
    private void makeParticipant(PageRow p, UserId user, Instant now) {
        try {
            incidents.addMember(p.incident(), user, IncidentPort.MemberReason.PAGED);
            paged.grantPagedParticipation(p.org(), user, p.incident(), now);
        } catch (RuntimeException e) {
            LOG.warn("Could not record paged participation of {} in {}: {}", user.value(), p.incident().value(), e.getClass().getSimpleName());
        }
    }

    // ---- escalation

    /** The next channel (in the page's order) for every direct page whose wait for an acknowledgement has run out. */
    public void escalateDue() {
        for (PageRow p : repo.due(clock.instant())) {
            try {
                escalate(p.id(), false);
            } catch (RuntimeException e) {
                LOG.error("Escalation of page {} failed", p.id().value(), e);
            }
        }
    }

    /** @param force true when a delivery was reported undelivered: try the next channel now instead of waiting for the timeout */
    public void escalate(PageId id, boolean force) {
        locks.run(id.value(), () -> escalateLocked(id, force));
    }

    private void escalateLocked(PageId id, boolean force) {
        PageRow p = repo.find(id).orElse(null);
        if (p == null || p.state() != PageState.DISPATCHED || p.route() == PageRoute.ON_CALL_TOOL) {
            return;
        }
        Instant now = clock.instant();
        if (!force && (p.nextEscalationAt() == null || p.nextEscalationAt().isAfter(now))) {
            return;
        }
        Set<PageChannel> attempted = new LinkedHashSet<>(repo.deliveries(id).stream().map(PageDelivery::channel).toList());
        List<Rcpt> to = repo.recipients(id).stream().map(r -> new Rcpt(r.userId(), r.displayName(), r.externalRef())).toList();
        PageMessage msg = messages.of(p);
        List<Attempt> attempts = new ArrayList<>();
        boolean any = false;
        for (PageChannel c : p.channelOrder()) {
            if (attempted.contains(c) || !available(c, p.org())) {
                continue;
            }
            any = true;
            attempted.add(c);
            List<Attempt> a = send(p, c, to, msg);
            attempts.addAll(a);
            if (a.stream().anyMatch(Attempt::ok)) {
                break;
            }
        }
        if (!any) {
            if (!force) {
                unacknowledged(p, now);
            }
            return;
        }
        uow.run(out -> {
            attempts.forEach(a -> repo.addDelivery(id, a.channel(), a.recipient(), now, a.status(), a.error()));
            repo.setNextEscalation(id, now.plus(p.ackTimeout()));
            return null;
        });
    }

    private void unacknowledged(PageRow p, Instant now) {
        uow.run(out -> {
            if (repo.markUnacknowledged(p.id(), now)) {
                out.add(new PageUnacknowledged(UUID.randomUUID(), p.org(), now, p.incident(), Caller.SYSTEM, p.id()));
                audit.record(out, p.org(), Caller.SYSTEM, AuditRecorder.PAGE, p.id().value(), AuditEvent.Action.UPDATED, Map.of("state", "DISPATCHED"),
                        Map.of("state", "UNACKNOWLEDGED"));
            }
            return null;
        });
    }

    /**
     * A provider reported the late fate of a delivery. UNDELIVERED and FAILED start the next channel at once on a direct page that
     * is still waiting; DELIVERED only updates the record.
     */
    public void deliveryStatus(PageId id, PageChannel channel, DeliveryStatus status, String error) {
        PageRow p = repo.find(id).orElseThrow(() -> new NotFoundException("Page not found"));
        if (status == null) {
            return;
        }
        uow.run(out -> {
            repo.updateDeliveryStatus(id, channel, status, error);
            return null;
        });
        if ((status == DeliveryStatus.UNDELIVERED || status == DeliveryStatus.FAILED) && p.state() == PageState.DISPATCHED) {
            escalate(id, true);
        }
    }


    /** Resolves a provider call outside the dispatcher: kept here so cancellation uses the same timeout. */
    public void resolveInTool(PageRow p) {
        if (p.tool() == null || p.providerRef() == null) {
            return;
        }
        OnCallProvider provider = providers.orderedStream().filter(x -> x.tool() == p.tool()).findFirst().orElse(null);
        if (provider == null) {
            return;
        }
        try {
            timeouts.call(() -> {
                provider.resolve(p.org(), p.providerRef());
                return null;
            });
        } catch (RuntimeException e) {
            LOG.warn("Could not resolve tool page {}: {}", p.providerRef(), e.getClass().getSimpleName());
        }
    }

}
