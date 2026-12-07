package com.firebreak.people.api;

import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import com.firebreak.people.api.spi.ExternalResponder;
import java.time.Instant;
import java.util.List;

/** Paging a person, team or service and tracking acknowledgements (FR-PPL-04). */
public interface PagingService {

    PageView page(IncidentId incident, PageTarget target, PageOptions options);

    /** @throws com.firebreak.common.ConflictException when the page already ended */
    void cancel(PageId page);

    /** First acknowledgement wins; later ones are recorded as participants only. */
    PageView acknowledge(PageId page, UserId user, AckSource source);

    /** Tool webhook; unknown references are buffered briefly and then ignored. */
    void recordProviderAck(OrgId org, OnCallTool tool, String providerRef, ExternalResponder who, Instant at);

    /** Late provider status callback; UNDELIVERED may start the next fallback channel. */
    void recordDeliveryStatus(PageId page, PageChannel channel, DeliveryStatus status, String error);

    List<PageView> list(IncidentId incident);
}
