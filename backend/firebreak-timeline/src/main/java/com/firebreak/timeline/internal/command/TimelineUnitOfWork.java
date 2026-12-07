package com.firebreak.timeline.internal.command;

import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Runs a change in one transaction and publishes its events (and audit) at the end of the work, still inside the
 * transaction. Listeners run after commit (Spring Modulith), so a rollback publishes nothing (PUB-013) and a slow listener
 * never holds up the change. When the work throws, nothing is published.
 */
@Component
public class TimelineUnitOfWork {

    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;

    public TimelineUnitOfWork(TransactionOperations tx, ApplicationEventPublisher events) {
        this.tx = tx;
        this.events = events;
    }

    public <T> T run(Function<Outbox, T> work) {
        return tx.execute(status -> {
            Outbox out = new Outbox();
            T result = work.apply(out);
            out.flushTo(events);
            return result;
        });
    }

    public void runVoid(java.util.function.Consumer<Outbox> work) {
        run(out -> {
            work.accept(out);
            return null;
        });
    }
}
