package com.firebreak.people.internal.paging;

import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageReason;
import com.firebreak.people.api.PageRoute;
import com.firebreak.people.api.PageState;
import com.firebreak.people.api.TargetType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A page as stored. {@code title} is null for restricted incidents: the title is never stored with the page, so it cannot
 * leak into a message, a view or an event (FR-DEC-07). {@code channelOrder} and {@code ackTimeout} are the settings
 * snapshotted at trigger time; {@code nextEscalationAt} drives the sweeper and survives a restart.
 */
public record PageRow(PageId id, OrgId org, IncidentId incident, TargetType targetType, UUID targetId, PageRoute route, PageReason reason,
        Long incidentNumber, String title, String severity, boolean restricted, String message, Actor triggeredBy, Instant triggeredAt,
        Instant dispatchedAt, OnCallTool tool, String providerRef, PageState state, boolean fallback, UserId ackedBy, Instant ackedAt,
        AckSource ackSource, Instant endedAt, String endReason, List<PageChannel> channelOrder, Duration ackTimeout, Instant nextEscalationAt,
        String declarationKey) {

    public PageRow {
        channelOrder = List.copyOf(channelOrder);
    }

    public boolean terminal() {
        return state == PageState.ACKNOWLEDGED || state == PageState.FAILED || state == PageState.CANCELLED;
    }

    public boolean open() {
        return state == PageState.TRIGGERED || state == PageState.DISPATCHED;
    }
}
