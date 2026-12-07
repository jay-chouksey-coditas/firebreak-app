package com.firebreak.people.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A page with its state and deliveries. Never carries the incident title. */
public record PageView(PageId id, IncidentId incidentId, TargetType targetType, UUID targetId, PageRoute route, PageReason reason,
        PageState state, List<PageRecipient> recipients, List<PageDelivery> deliveries, OnCallTool tool, String providerRef, String severity,
        boolean fallback, Instant triggeredAt, Instant dispatchedAt, UserId acknowledgedBy, Instant acknowledgedAt, AckSource ackSource,
        Instant endedAt, String endReason) {

    public PageView {
        recipients = List.copyOf(recipients);
        deliveries = List.copyOf(deliveries);
    }
}
