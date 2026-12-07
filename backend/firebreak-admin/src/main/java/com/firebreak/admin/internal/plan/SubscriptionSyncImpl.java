package com.firebreak.admin.internal.plan;

import com.firebreak.admin.api.Plan;
import com.firebreak.admin.api.SubscriptionSync;
import com.firebreak.admin.api.events.PlanChanged;
import com.firebreak.admin.internal.org.OrgRepository;
import com.firebreak.admin.internal.org.Organisation;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only writer of plan and purchased seats (A1). Takes the organisation lock, so two updates for one organisation
 * run one at a time; an update older than the last applied one is ignored (G-23); repeating an update changes nothing
 * and publishes nothing.
 */
@Service
public class SubscriptionSyncImpl implements SubscriptionSync {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionSyncImpl.class);
    private static final Actor ACTOR = new Actor.IntegrationActor("billing");

    private final OrgRepository orgs;
    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final JsonMapper json;

    SubscriptionSyncImpl(OrgRepository orgs, TransactionOperations tx, ApplicationEventPublisher events, Clock clock,
            JsonMapper json) {
        this.orgs = orgs;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.json = json;
    }

    @Override
    public void applySubscription(OrgId org, Plan plan, Integer purchasedSeats, String subscriptionRef, Instant effectiveAt) {
        Objects.requireNonNull(org, "org");
        Objects.requireNonNull(effectiveAt, "effectiveAt");
        if (plan == null) {
            throw new ValidationException("Invalid subscription", List.of("plan is required"));
        }
        if (plan == Plan.PAID && (purchasedSeats == null || purchasedSeats < 1)) {
            throw new ValidationException("Invalid subscription", List.of("a Paid plan has at least 1 purchased seat"));
        }
        Integer seats = plan == Plan.FREE ? null : purchasedSeats;
        tx.executeWithoutResult(status -> {
            Organisation before = orgs.findForUpdate(org).orElseThrow(() -> new NotFoundException("Organisation not found"));
            Instant last = orgs.lastAppliedEffectiveAt(org).orElse(null);
            if (last != null && effectiveAt.isBefore(last)) {
                log.info("Ignored an older subscription update for org {} ({} < {})", org.value(), effectiveAt, last);
                return;
            }
            boolean changed = before.plan() != plan || !Objects.equals(before.purchasedSeats(), seats);
            orgs.updateSubscription(org, plan, seats, subscriptionRef, effectiveAt);
            if (!changed) {
                return;
            }
            Instant now = Instant.now(clock);
            events.publishEvent(new PlanChanged(UUID.randomUUID(), org, now, before.plan(), plan, seats));
            events.publishEvent(new AuditEvent(UUID.randomUUID(), org, ACTOR, "Subscription", org.value().toString(),
                    AuditEvent.Action.UPDATED, snapshot(before.plan(), before.purchasedSeats()), snapshot(plan, seats), now));
        });
    }

    private String snapshot(Plan plan, Integer seats) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("plan", plan.name());
        m.put("purchasedSeats", seats);
        return json.writeValueAsString(m);
    }
}
