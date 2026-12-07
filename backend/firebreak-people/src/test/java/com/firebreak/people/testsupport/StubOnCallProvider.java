package com.firebreak.people.testsupport;

import com.firebreak.common.OrgId;
import com.firebreak.people.api.OnCallResponder;
import com.firebreak.people.api.OnCallTool;
import com.firebreak.people.api.spi.OnCallProvider;
import com.firebreak.people.api.spi.OnCallReferenceNotFoundException;
import com.firebreak.people.api.spi.OnCallRef;
import com.firebreak.people.api.spi.PageMessage;
import com.firebreak.people.api.spi.ProviderPage;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Configurable on-call tool: connection, responders, latency, failures, unknown references and call recorders. */
public class StubOnCallProvider implements OnCallProvider {

    public record Trigger(OrgId org, OnCallRef ref, PageMessage message, String providerRef) {
    }

    private final OnCallTool tool;
    public volatile boolean connected = true;
    public volatile List<OnCallResponder> responders = List.of();
    public volatile Duration latency = Duration.ZERO;
    public volatile RuntimeException failure;
    public volatile boolean failTriggerOnly;
    public final Set<String> unknownRefs = java.util.Collections.synchronizedSet(new HashSet<>());
    public final AtomicInteger lookups = new AtomicInteger();
    public final List<Trigger> triggers = new CopyOnWriteArrayList<>();
    public final List<String> resolved = new CopyOnWriteArrayList<>();
    public volatile RuntimeException resolveFailure;
    private final AtomicInteger counter = new AtomicInteger();

    public StubOnCallProvider(OnCallTool tool) {
        this.tool = tool;
    }

    @Override
    public OnCallTool tool() {
        return tool;
    }

    @Override
    public boolean isConnected(OrgId org) {
        return connected;
    }

    private void delay() {
        if (!latency.isZero()) {
            try {
                Thread.sleep(latency.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    @Override
    public List<OnCallResponder> currentOnCall(OrgId org, OnCallRef ref) {
        lookups.incrementAndGet();
        delay();
        if (unknownRefs.contains(ref.externalId())) {
            throw new OnCallReferenceNotFoundException(ref.externalId());
        }
        if (failure != null && !failTriggerOnly) {
            throw failure;
        }
        return responders;
    }

    @Override
    public ProviderPage trigger(OrgId org, OnCallRef ref, PageMessage msg) {
        delay();
        if (unknownRefs.contains(ref.externalId())) {
            throw new OnCallReferenceNotFoundException(ref.externalId());
        }
        if (failure != null) {
            throw failure;
        }
        String providerRef = tool.name().toLowerCase() + "-" + counter.incrementAndGet();
        triggers.add(new Trigger(org, ref, msg, providerRef));
        return new ProviderPage(providerRef, responders);
    }

    @Override
    public void resolve(OrgId org, String providerRef) {
        if (resolveFailure != null) {
            throw resolveFailure;
        }
        resolved.add(providerRef);
    }
}
