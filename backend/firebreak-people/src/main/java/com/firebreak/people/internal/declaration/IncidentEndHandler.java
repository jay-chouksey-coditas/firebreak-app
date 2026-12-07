package com.firebreak.people.internal.declaration;

import com.firebreak.common.UserId;
import com.firebreak.people.api.LeaveReason;
import com.firebreak.people.internal.paging.PageRepository;
import com.firebreak.people.internal.paging.PagingServiceImpl;
import com.firebreak.people.internal.participant.ParticipantServiceImpl;
import com.firebreak.people.internal.port.PagedParticipationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * An incident ended (specs 6): open pages are cancelled (tool pages resolved), open sessions closed so active hours stop, and
 * paged participation ends. Acknowledged pages and role assignments stay as they are. A reopened incident triggers nothing.
 * Redelivery changes nothing: the pages are already cancelled and the sessions already closed.
 */
@Component
public class IncidentEndHandler {

    private static final Logger LOG = LoggerFactory.getLogger(IncidentEndHandler.class);

    private final PagingServiceImpl paging;
    private final PageRepository pages;
    private final ParticipantServiceImpl participants;
    private final PagedParticipationPort paged;
    private final ProcessedEventLog log;

    public IncidentEndHandler(PagingServiceImpl paging, PageRepository pages, ParticipantServiceImpl participants, PagedParticipationPort paged,
            ProcessedEventLog log) {
        this.paging = paging;
        this.pages = pages;
        this.participants = participants;
        this.paged = paged;
        this.log = log;
    }

    public void handle(IncidentEndedFacts f) {
        if (log.seen(f.eventId())) {
            return;
        }
        if (!f.ended()) {
            log.setEnded(f.org(), f.incident(), false);
            log.mark(f.eventId());
            return;
        }
        log.setEnded(f.org(), f.incident(), true);
        paging.cancelOpenPages(f.org(), f.incident(), f.reason() == null ? "Incident ended" : f.reason(), f.actor());
        participants.endAllSessions(f.org(), f.incident(), LeaveReason.INCIDENT_ENDED, f.actor());
        for (UserId user : pages.pagedUsers(f.incident())) {
            try {
                paged.endPagedParticipation(f.org(), user, f.incident());
            } catch (RuntimeException e) {
                LOG.warn("Could not end paged participation of {} in {}: {}", user.value(), f.incident().value(), e.getClass().getSimpleName());
            }
        }
        log.mark(f.eventId());
    }
}
