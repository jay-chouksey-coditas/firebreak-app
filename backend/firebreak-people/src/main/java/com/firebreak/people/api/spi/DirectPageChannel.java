package com.firebreak.people.api.spi;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.PageChannel;

/** Built-in push, SMS, voice and Slack delivery, implemented by integrations (NFR-02). Every call runs under a 3 s timeout. */
public interface DirectPageChannel {

    /** PUSH, SLACK, SMS or VOICE. */
    PageChannel channel();

    boolean isAvailable(OrgId org);

    DeliveryResult deliver(OrgId org, DeliveryTarget to, PageMessage msg, AckLink ackLink);
}
