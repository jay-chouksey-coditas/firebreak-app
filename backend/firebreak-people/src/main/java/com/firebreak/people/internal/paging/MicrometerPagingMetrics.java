package com.firebreak.people.internal.paging;

import com.firebreak.people.api.PageRoute;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** {@code paging.dispatch.latency}: time from trigger to first dispatch, tagged by route (NFR-04, 10 s budget). */
@Component
public class MicrometerPagingMetrics implements PagingMetrics {

    private final MeterRegistry registry;

    public MicrometerPagingMetrics(ObjectProvider<MeterRegistry> registry) {
        this.registry = registry.getIfAvailable(SimpleMeterRegistry::new);
    }

    @Override
    public void dispatched(PageRoute route, boolean fallback, Duration latency) {
        Timer.builder("paging.dispatch.latency").tag("route", route.name()).tag("fallback", String.valueOf(fallback))
                .publishPercentiles(0.5, 0.95, 0.99).register(registry).record(latency);
    }
}
