package com.firebreak.people.internal.paging;

import com.firebreak.people.api.PageRoute;
import java.time.Duration;

/** Measures NFR-04: time from the page being triggered to its first dispatch. */
public interface PagingMetrics {

    void dispatched(PageRoute route, boolean fallback, Duration latency);

    PagingMetrics NONE = (route, fallback, latency) -> {
    };
}
