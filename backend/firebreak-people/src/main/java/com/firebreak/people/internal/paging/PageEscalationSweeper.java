package com.firebreak.people.internal.paging;

import com.firebreak.people.internal.SpiTimeouts;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Persisted timers for direct pages (NFR-02): every 5 s it moves pages whose wait for an acknowledgement has run out to their
 * next channel, or to UNACKNOWLEDGED when none is left. State lives in the database, so a restart loses no escalation.
 * Pages stuck in TRIGGERED (an executor lost to a restart) are dispatched again.
 */
@Component
public class PageEscalationSweeper {

    private static final Logger LOG = LoggerFactory.getLogger(PageEscalationSweeper.class);
    /** A page still TRIGGERED after this long was lost with its executor. */
    static final Duration STALE_TRIGGERED = Duration.ofSeconds(30);

    private final PageDispatcher dispatcher;
    private final PageRepository repo;
    private final Clock clock;

    public PageEscalationSweeper(PageDispatcher dispatcher, PageRepository repo, Clock clock) {
        this.dispatcher = dispatcher;
        this.repo = repo;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${firebreak.people.sweep-interval:PT5S}", initialDelayString = "${firebreak.people.sweep-interval:PT5S}")
    void scheduled() {
        try {
            runDue();
        } catch (RuntimeException e) {
            LOG.error("Page escalation sweep failed", e);
        }
    }

    /** One pass; also called directly by tests with a fake clock. */
    public void runDue() {
        dispatcher.escalateDue();
        for (PageRow p : repo.staleTriggered(clock.instant().minus(STALE_TRIGGERED))) {
            dispatcher.dispatch(p.id());
        }
    }
}
