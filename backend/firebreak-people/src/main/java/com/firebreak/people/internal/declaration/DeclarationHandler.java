package com.firebreak.people.internal.declaration;

import com.firebreak.common.Actor;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.internal.assignment.RoleAssignmentServiceImpl;
import com.firebreak.people.internal.paging.PagingServiceImpl;
import com.firebreak.people.internal.port.IncidentPort;
import java.util.Comparator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Side effects of a declaration (FR-PPL-02, FR-DEC-04): the declarer becomes IC and participant (only a person, never an
 * alert or system), and every affected service is paged once. Every step is idempotent (the IC once ever, one page per
 * incident and service), so redelivery or a replay with a new event id changes nothing. Severity changes and later changes of
 * the affected services never page (C6): paging more is a deliberate click.
 */
@Component
public class DeclarationHandler {

    private static final Logger LOG = LoggerFactory.getLogger(DeclarationHandler.class);

    private final RoleAssignmentServiceImpl assignments;
    private final PagingServiceImpl paging;
    private final ProcessedEventLog log;

    public DeclarationHandler(RoleAssignmentServiceImpl assignments, PagingServiceImpl paging, ProcessedEventLog log) {
        this.assignments = assignments;
        this.paging = paging;
        this.log = log;
    }

    public void handle(DeclaredFacts f) {
        if (log.seen(f.eventId())) {
            return;
        }
        if (f.actor() instanceof Actor.UserActor u) {
            try {
                assignments.assignDefaultIc(f.org(), f.incident(), u.userId(), f.actor());
            } catch (RuntimeException e) {
                LOG.warn("Could not make {} the IC of {}: {}", u.userId().value(), f.incident().value(), e.getClass().getSimpleName());
            }
        }
        // a Resolved that arrived first already ended the incident: nobody is paged for it any more
        if (!log.ended(f.incident())) {
            IncidentPort.IncidentInfo facts = new IncidentPort.IncidentInfo(f.incident(), f.org(), f.number(), f.title(), f.severity(), f.restricted(),
                    false, f.services());
            f.services().stream().sorted(Comparator.comparing(s -> s.value().toString()))
                    .forEach(s -> paging.triggerDeclarationPage(f.org(), facts, PageTarget.service(s), f.actor()));
        }
        log.mark(f.eventId());
    }
}
