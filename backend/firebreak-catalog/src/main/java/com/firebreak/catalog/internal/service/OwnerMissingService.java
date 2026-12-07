package com.firebreak.catalog.internal.service;

import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.ServiceUpdated;
import com.firebreak.catalog.internal.persistence.ServiceRepository;
import com.firebreak.catalog.internal.persistence.ServiceRow;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.OrgId;
import com.firebreak.common.TeamId;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * Flags the services of an archived team as ownerMissing (specs 6). Safe to run twice for the same team: only
 * services not yet flagged change, so a redelivered event does nothing. The owning team id is kept until an admin
 * reassigns it. ACTIVE services publish ServiceUpdated and an audit event; archived ones are flagged silently.
 */
@Service
public class OwnerMissingService {

    public static final Actor ACTOR = new Actor.SystemActor("catalog");

    private final ServiceRepository repo;
    private final ServiceViews views;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;

    public OwnerMissingService(ServiceRepository repo, ServiceViews views, TransactionOperations tx,
            ApplicationEventPublisher events, Clock clock, JsonMapper json) {
        this.repo = repo;
        this.views = views;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
    }

    /** @return how many services were newly flagged */
    public int flag(OrgId org, TeamId team) {
        Integer n = tx.execute(status -> {
            List<ServiceRow> rows = repo.findNotYetFlagged(org, team);
            if (rows.isEmpty()) {
                return 0;
            }
            List<ServiceView> before = views.views(org, rows);
            Instant now = Instant.now(clock);
            repo.flagOwnerMissing(org, team, now);
            Outbox out = new Outbox();
            for (ServiceView b : before) {
                if (b.status() != com.firebreak.catalog.api.ServiceStatus.ACTIVE) {
                    continue;
                }
                ServiceView a = new ServiceView(b.id(), b.orgId(), b.key(), b.name(), b.owningTeamId(), b.tier(), b.onCallRef(),
                        b.status(), true, b.version() + 1, b.createdAt(), now, b.dependsOn(), b.runbooks(),
                        b.alertMatchRules(), b.warnings());
                out.add(new ServiceUpdated(UUID.randomUUID(), org, now, ACTOR, b.id(), b.name(), b.owningTeamId(), b.tier(),
                        b.onCallRef(), Set.of(ChangeSet.OWNER_MISSING)));
                out.add(new AuditEvent(UUID.randomUUID(), org, ACTOR, ServiceWriter.ENTITY_TYPE, b.id().value().toString(),
                        AuditEvent.Action.UPDATED, AuditJson.of(json, b), AuditJson.of(json, a), now));
            }
            out.flushTo(events);
            return rows.size();
        });
        return n == null ? 0 : n;
    }
}
