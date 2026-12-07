package com.firebreak.people.testsupport;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.spi.AckLink;
import com.firebreak.people.api.spi.DeliveryResult;
import com.firebreak.people.api.spi.DeliveryTarget;
import com.firebreak.people.api.spi.DirectPageChannel;
import com.firebreak.people.api.spi.PageMessage;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Configurable direct channel: availability, outcome, latency and a call recorder. */
public class StubDirectPageChannel implements DirectPageChannel {

    public record Call(DeliveryTarget to, PageMessage message, AckLink link) {
    }

    private final PageChannel channel;
    public volatile boolean available = true;
    public volatile boolean fails;
    public volatile RuntimeException throwing;
    public volatile Duration latency = Duration.ZERO;
    public final List<Call> calls = new CopyOnWriteArrayList<>();

    public StubDirectPageChannel(PageChannel channel) {
        this.channel = channel;
    }

    @Override
    public PageChannel channel() {
        return channel;
    }

    @Override
    public boolean isAvailable(OrgId org) {
        return available;
    }

    @Override
    public DeliveryResult deliver(OrgId org, DeliveryTarget to, PageMessage msg, AckLink ackLink) {
        calls.add(new Call(to, msg, ackLink));
        if (!latency.isZero()) {
            try {
                Thread.sleep(latency.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        if (throwing != null) {
            throw throwing;
        }
        return fails ? DeliveryResult.failed(channel + " rejected the message") : DeliveryResult.success();
    }
}
