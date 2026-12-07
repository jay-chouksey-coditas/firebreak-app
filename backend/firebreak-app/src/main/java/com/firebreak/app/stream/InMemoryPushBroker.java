package com.firebreak.app.stream;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Delivers to the listeners of this JVM only, synchronously. For a single node and for tests. */
public class InMemoryPushBroker implements PushBroker {

    private static final Logger LOG = LoggerFactory.getLogger(InMemoryPushBroker.class);

    private final List<Consumer<PushMessage>> listeners = new CopyOnWriteArrayList<>();

    @Override
    public void publish(PushMessage message) {
        for (Consumer<PushMessage> listener : listeners) {
            try {
                listener.accept(message);
            } catch (RuntimeException e) {
                LOG.warn("A push listener failed for event {}", message.eventId(), e);
            }
        }
    }

    @Override
    public void subscribe(Consumer<PushMessage> localDelivery) {
        listeners.add(localDelivery);
    }
}
