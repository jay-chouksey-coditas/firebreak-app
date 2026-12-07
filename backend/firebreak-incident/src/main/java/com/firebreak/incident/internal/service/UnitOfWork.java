package com.firebreak.incident.internal.service;

import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Runs a change in one transaction and publishes its events (and audit) once the writes have succeeded. Listeners run
 * after commit (Spring Modulith), so a slow or failing listener never holds up or rolls back the change (NFR-01, NFR-02).
 */
@Component
public class UnitOfWork {

    private final TransactionOperations tx;
    private final ApplicationEventPublisher events;

    public UnitOfWork(TransactionOperations tx, ApplicationEventPublisher events) {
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
}
