package com.firebreak.app.stream;

import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.admin.api.events.SeatlessParticipationRecorded;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.IncidentEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Turns events the modules marked as client-visible ({@link PushedToClients}, the marker lives in {@code admin.api.events},
 * ambiguity D) into {@link PushMessage}s for the {@link PushBroker}.
 *
 * <ul>
 *   <li>After commit only: a rolled-back transaction pushes nothing; an event published outside a transaction is pushed
 *       at once.
 *   <li>An incident event goes to {@code incident:<id>} and, tagged with its incident, to {@code org:<id>}; any other
 *       event goes to {@code org:<id>}. The access filter decides who actually receives each.
 *   <li>Never relayed: {@link AuditEvent} (not client-visible) and {@link SeatlessParticipationRecorded} (admin-only
 *       signal, decision K3).
 *   <li>The same event id is relayed once (redelivery after a restart or a retry is dropped).
 * </ul>
 */
@Component
public class ClientVisibleEventRelay {

    private static final Logger LOG = LoggerFactory.getLogger(ClientVisibleEventRelay.class);
    private static final int REMEMBER = 10_000;

    private final PushBroker broker;
    private final Map<UUID, Boolean> seen = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
            return size() > REMEMBER;
        }
    });

    ClientVisibleEventRelay(PushBroker broker) {
        this.broker = broker;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void on(PushedToClients event) {
        relay(event);
    }

    void relay(Object event) {
        if (!(event instanceof PushedToClients pushed) || event instanceof AuditEvent
                || event instanceof SeatlessParticipationRecorded) {
            return;
        }
        if (seen.putIfAbsent(pushed.eventId(), Boolean.TRUE) != null) {
            return;
        }
        String type = event.getClass().getSimpleName();
        List<PushMessage> messages = new ArrayList<>(2);
        if (event instanceof IncidentEvent incidentEvent) {
            UUID incident = incidentEvent.incidentId().value();
            String ref = "/api/v1/incidents/" + incident;
            messages.add(new PushMessage(pushed.eventId(), Topic.incident(incident), pushed.orgId(), type, incident, ref));
            messages.add(new PushMessage(pushed.eventId(), Topic.org(pushed.orgId().value()), pushed.orgId(), type, incident, ref));
        } else {
            messages.add(new PushMessage(pushed.eventId(), Topic.org(pushed.orgId().value()), pushed.orgId(), type, null, null));
        }
        for (PushMessage message : messages) {
            try {
                broker.publish(message);
            } catch (RuntimeException e) {
                // Push is best effort: clients resync on reconnect, and a failed push must never fail the business write.
                LOG.warn("Could not push event {} to {}", pushed.eventId(), message.topic(), e);
            }
        }
    }
}
