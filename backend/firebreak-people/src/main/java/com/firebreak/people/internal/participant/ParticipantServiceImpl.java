package com.firebreak.people.internal.participant;

import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.LeaveReason;
import com.firebreak.people.api.ParticipantService;
import com.firebreak.people.api.ParticipantSession;
import com.firebreak.people.api.ParticipantView;
import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.events.ParticipantLeft;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.Locks;
import com.firebreak.people.internal.UnitOfWork;
import com.firebreak.people.internal.port.DirectoryPort;
import com.firebreak.people.internal.port.IncidentPort;
import com.firebreak.people.internal.port.OrgAccessPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Participants and their sessions (FR-PPL-06, FR-ADM-06). Joining and leaving are idempotent per (incident, user) under a
 * striped lock; rejoining opens a new session and keeps the original join source. A person is seatless only when they joined by
 * acknowledging a page without an Admin or Responder seat.
 */
@Service
public class ParticipantServiceImpl implements ParticipantService {

    private final ParticipantRepository participants;
    private final IncidentPort incidents;
    private final DirectoryPort directory;
    private final OrgAccessPort access;
    private final Caller caller;
    private final UnitOfWork uow;
    private final Clock clock;
    private final Locks locks = new Locks(256);

    public ParticipantServiceImpl(ParticipantRepository participants, IncidentPort incidents, DirectoryPort directory, OrgAccessPort access,
            Caller caller, UnitOfWork uow, Clock clock) {
        this.participants = participants;
        this.incidents = incidents;
        this.directory = directory;
        this.access = access;
        this.caller = caller;
        this.uow = uow;
        this.clock = clock;
    }

    @Override
    public List<ParticipantView> list(IncidentId incident) {
        incidents.requireView(incident);
        Instant now = clock.instant();
        return participants.list(incident).stream().map(r -> view(incident, r, now)).toList();
    }

    private ParticipantView view(IncidentId incident, ParticipantRepository.Row r, Instant now) {
        List<ParticipantSession> sessions = participants.sessions(incident, r.userId());
        Instant first = sessions.isEmpty() ? null : sessions.get(0).joinedAt();
        Instant lastLeft = sessions.stream().map(ParticipantSession::leftAt).filter(Objects::nonNull).max(Instant::compareTo).orElse(null);
        ParticipantSession open = sessions.stream().filter(s -> s.leftAt() == null).findFirst().orElse(null);
        Duration activeFor = open == null ? Duration.ZERO : Duration.between(open.joinedAt(), now);
        return new ParticipantView(r.userId(), r.joinSource(), r.seatless(), sessions, participants.currentRoleKeys(incident, r.userId()), first,
                lastLeft, activeFor);
    }

    @Override
    public ParticipantView join(IncidentId incident, UserId user, JoinSource source) {
        OrgId org = caller.org();
        IncidentPort.IncidentInfo info = incidents.incident(incident).orElseThrow(() -> new NotFoundException("Incident not found"));
        if (info.ended()) {
            throw new ConflictException("The incident has ended");
        }
        return join(org, incident, user, source, caller.actor());
    }

    /** For callers that already know the organisation and that the incident is open (handlers, acknowledgements). */
    public ParticipantView join(OrgId org, IncidentId incident, UserId user, JoinSource source, Actor actor) {
        Objects.requireNonNull(source, "source");
        if (directory.user(org, user).isEmpty()) {
            throw new ValidationException("Request is invalid", List.of("userId: not a user of this organisation"));
        }
        return locks.with(List.of(incident, user), () -> uow.run(out -> {
            Instant now = clock.instant();
            var existing = participants.find(incident, user);
            if (existing.isPresent() && participants.openSession(incident, user).isPresent()) {
                return view(incident, existing.get(), now);
            }
            boolean seatless = source == JoinSource.PAGE_ACK && !access.hasSeat(org, user);
            if (existing.isEmpty()) {
                participants.insertIfAbsent(org, incident, user, source, seatless);
            }
            participants.openSession(incident, user, now, source);
            boolean flag = existing.map(ParticipantRepository.Row::seatless).orElse(seatless);
            out.add(new ParticipantJoined(UUID.randomUUID(), org, now, incident, actor, user, source, flag));
            return view(incident, participants.find(incident, user).orElseThrow(), now);
        }));
    }

    @Override
    public void leave(IncidentId incident, UserId user) {
        incidents.requireView(incident);
        closeSession(caller.org(), incident, user, LeaveReason.LEFT, caller.actor());
    }

    /** Closes the open session of one user, if any. Used by leave and shift handovers. */
    public void closeSession(OrgId org, IncidentId incident, UserId user, LeaveReason reason, Actor actor) {
        locks.run(List.of(incident, user), () -> uow.run(out -> {
            participants.openSession(incident, user).ifPresent(s -> close(out, org, incident, s, reason, actor));
            return null;
        }));
    }

    /** Closes every open session of the incident (the incident ended, so active hours stop counting). */
    public int endAllSessions(OrgId org, IncidentId incident, LeaveReason reason, Actor actor) {
        return uow.run(out -> {
            var open = participants.openSessions(incident);
            open.forEach(s -> close(out, org, incident, s, reason, actor));
            return open.size();
        });
    }

    private void close(com.firebreak.people.internal.Outbox out, OrgId org, IncidentId incident, ParticipantRepository.OpenSession s,
            LeaveReason reason, Actor actor) {
        Instant now = clock.instant();
        participants.closeSession(s.id(), now, reason);
        out.add(new ParticipantLeft(UUID.randomUUID(), org, now, incident, actor, s.userId(), reason, Duration.between(s.joinedAt(), now)));
    }

    @Override
    public boolean isActiveParticipant(IncidentId incident, UserId user) {
        return participants.openSession(incident, user).isPresent();
    }
}
