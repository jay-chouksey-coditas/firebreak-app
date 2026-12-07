package com.firebreak.people.internal.paging;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.DeliveryStatus;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageRecipient;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.events.PageAcknowledged;
import com.firebreak.people.api.spi.ExternalResponder;
import com.firebreak.people.internal.AuditRecorder;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.participant.ParticipantServiceImpl;
import com.firebreak.people.internal.port.DirectoryPort;
import com.firebreak.people.internal.port.IncidentPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Acknowledgements (FR-PPL-04, FR-PPL-06): from the web, a link, SMS, voice, Slack and the on-call tools. The first one wins
 * through a compare-and-set on the page state; later ones only make the acker a participant. An acker becomes a participant
 * (seatless without a paid seat). Provider webhooks never throw: an unknown reference is buffered briefly, then dropped.
 */
@Component
public class AckService {

    private static final Logger LOG = LoggerFactory.getLogger(AckService.class);
    /** How long an ack that arrived before its page stored the provider reference is kept. */
    static final Duration PENDING_RETENTION = Duration.ofMinutes(5);

    private final PageRepository repo;
    private final UnitOfWork uow;
    private final AuditRecorder audit;
    private final DirectoryPort directory;
    private final IncidentPort incidents;
    private final ParticipantServiceImpl participants;
    private final Caller caller;
    private final Clock clock;

    public AckService(PageRepository repo, UnitOfWork uow, AuditRecorder audit, DirectoryPort directory, IncidentPort incidents,
            ParticipantServiceImpl participants, Caller caller, Clock clock) {
        this.repo = repo;
        this.uow = uow;
        this.audit = audit;
        this.directory = directory;
        this.incidents = incidents;
        this.participants = participants;
        this.caller = caller;
        this.clock = clock;
    }

    /**
     * @throws NotFoundException unknown page, other organisation, or an incident the user cannot see
     * @throws ForbiddenException a signed-in user who was not paged
     * @throws ConflictException the page was cancelled or failed
     */
    public PageRow acknowledge(PageId id, UserId user, AckSource source) {
        PageRow p = repo.find(id).orElseThrow(() -> new NotFoundException("Page not found"));
        if (caller.present() && !caller.org().equals(p.org())) {
            throw new NotFoundException("Page not found");
        }
        if (source == AckSource.WEB) {
            if (caller.present() && caller.user().filter(u -> !u.equals(user)).isPresent()) {
                throw new ForbiddenException("You can only acknowledge for yourself");
            }
            if (repo.recipients(id).stream().noneMatch(r -> user.equals(r.userId()))) {
                if (!incidents.canView(p.incident(), user)) {
                    throw new NotFoundException("Page not found");
                }
                throw new ForbiddenException("This page was not sent to you");
            }
        }
        if (directory.user(p.org(), user).isEmpty()) {
            throw new NotFoundException("Page not found");
        }
        Outcome o = apply(p, user, source, clock.instant(), actorOf(user));
        if (o == Outcome.REJECTED) {
            throw new ConflictException("The page was " + repo.find(id).orElse(p).state().name().toLowerCase() + " and can no longer be acknowledged");
        }
        return repo.find(id).orElse(p);
    }

    /** A tool reported an acknowledgement; never throws to the webhook caller. */
    public void recordProviderAck(OrgId org, OnCallTool tool, String providerRef, ExternalResponder who, Instant at) {
        if (org == null || tool == null || providerRef == null) {
            return;
        }
        Instant now = clock.instant();
        List<PageRow> pages = repo.byProviderRef(org, tool, providerRef);
        if (pages.isEmpty()) {
            repo.deletePendingAcksBefore(now.minus(PENDING_RETENTION));
            repo.addPendingAck(org, tool, providerRef, who == null ? null : who.name(), who == null ? null : who.email(),
                    who == null ? null : who.externalId(), at == null ? now : at, now);
            return;
        }
        for (PageRow p : pages) {
            try {
                applyProviderAck(p, who, at == null ? now : at);
            } catch (RuntimeException e) {
                LOG.warn("Provider ack for page {} failed: {}", p.id().value(), e.getClass().getSimpleName());
            }
        }
    }

    /** Applies acks that arrived before the page stored its provider reference. Called once the reference is stored. */
    public void applyPending(PageRow p) {
        if (p.tool() == null || p.providerRef() == null) {
            return;
        }
        for (PageRepository.PendingAck a : repo.pendingAcks(p.org(), p.tool(), p.providerRef())) {
            repo.deletePendingAck(a.id());
            if (a.at().isBefore(clock.instant().minus(PENDING_RETENTION))) {
                continue;
            }
            applyProviderAck(repo.find(p.id()).orElse(p), new ExternalResponder(a.whoExternal(), a.whoName(), a.whoEmail()), a.at());
        }
    }

    private void applyProviderAck(PageRow p, ExternalResponder who, Instant at) {
        UserId user = null;
        if (who != null && who.email() != null && !who.email().isBlank()) {
            user = repo.recipients(p.id()).stream().filter(r -> r.externalRef() != null && r.externalRef().equalsIgnoreCase(who.email()))
                    .map(PageRecipient::userId).filter(u -> u != null).findFirst()
                    .or(() -> directory.userByEmail(p.org(), who.email()).map(DirectoryPort.UserRef::id)).orElse(null);
        }
        // a tool clock that runs ahead of ours cannot put the ack before the page: clamped to the trigger time
        Instant ackAt = at.isBefore(p.triggeredAt()) ? p.triggeredAt() : at;
        apply(p, user, AckSource.TOOL, ackAt, user == null ? new Actor.IntegrationActor(p.tool().name().toLowerCase()) : actorOf(user));
    }

    private enum Outcome { ACKED, ALREADY, REJECTED }

    private Outcome apply(PageRow p, UserId user, AckSource source, Instant at, Actor actor) {
        PageRow current = repo.find(p.id()).orElse(p);
        if (current.state() == PageState.CANCELLED || current.state() == PageState.FAILED) {
            return Outcome.REJECTED;
        }
        boolean won = current.state() != PageState.ACKNOWLEDGED && uow.run(out -> {
            if (!repo.acknowledge(p.id(), user, at, source)) {
                return false;
            }
            out.add(new PageAcknowledged(UUID.randomUUID(), p.org(), clock.instant(), p.incident(), actor, p.id(), user, source, at));
            audit.record(out, p.org(), actor, AuditRecorder.PAGE, p.id().value(), AuditEvent.Action.UPDATED, Map.of("state", current.state().name()),
                    user == null ? Map.of("state", "ACKNOWLEDGED", "ackSource", source.name())
                            : Map.of("state", "ACKNOWLEDGED", "ackSource", source.name(), "acknowledgedBy", user.value().toString()));
            return true;
        });
        if (user != null) {
            if (!won) {
                recordExtraAck(p, user, source, at);
            }
            joinIncident(p, user, actor);
        }
        if (won) {
            return Outcome.ACKED;
        }
        PageState now = repo.find(p.id()).map(PageRow::state).orElse(PageState.ACKNOWLEDGED);
        return now == PageState.ACKNOWLEDGED ? Outcome.ALREADY : Outcome.REJECTED;
    }

    /** Someone other than the first acker acknowledged: kept as a delivery record, once per user. */
    private void recordExtraAck(PageRow p, UserId user, AckSource source, Instant at) {
        PageRow current = repo.find(p.id()).orElse(p);
        if (user.equals(current.ackedBy())) {
            return;
        }
        String name = directory.user(p.org(), user).map(DirectoryPort.UserRef::name).orElse(user.value().toString());
        boolean known = repo.deliveries(p.id()).stream().anyMatch(d -> d.recipient().equals(name) && d.error() != null && d.error().startsWith("Acknowledged"));
        if (!known) {
            uow.run(out -> {
                repo.addDelivery(p.id(), channelOf(source), name, at, DeliveryStatus.OK, "Acknowledged too (first by someone else)");
                return null;
            });
        }
    }

    private static PageChannel channelOf(AckSource source) {
        return switch (source) {
            case SMS -> PageChannel.SMS;
            case VOICE -> PageChannel.VOICE;
            case SLACK -> PageChannel.SLACK;
            case TOOL -> PageChannel.TOOL;
            default -> PageChannel.PUSH;
        };
    }

    private void joinIncident(PageRow p, UserId user, Actor actor) {
        try {
            incidents.addMember(p.incident(), user, IncidentPort.MemberReason.PAGED);
        } catch (RuntimeException e) {
            LOG.warn("Could not add {} as member of {}: {}", user.value(), p.incident().value(), e.getClass().getSimpleName());
        }
        participants.join(p.org(), p.incident(), user, JoinSource.PAGE_ACK, actor);
    }

    private static Actor actorOf(UserId user) {
        return new Actor.UserActor(user);
    }
}
