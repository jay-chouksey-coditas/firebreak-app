package com.firebreak.app.stream;

import java.util.function.Consumer;

/**
 * The seam between "an event happened" and "browsers hear about it" (decision K1). Today there are two implementations:
 * {@link InMemoryPushBroker} (one node) and {@code PostgresPushBroker} (several nodes over LISTEN/NOTIFY); Redis can
 * replace them later without any module noticing. Only app knows this type.
 *
 * <p>Contract: {@link #publish} makes the message reach the listeners of every node, this one included, exactly once per
 * node. Listeners must apply their own access checks; the broker does not.
 */
public interface PushBroker {

    void publish(PushMessage message);

    /** Registers a listener on this node. It is called on a broker thread and must not block. */
    void subscribe(Consumer<PushMessage> localDelivery);

    /**
     * Registers a listener for "messages may have been missed" (for example the database connection that carries
     * notifications was lost). Streams answer by telling every browser to resync (gap G6). Single-node brokers never
     * lose messages, so the default does nothing.
     */
    default void onGap(Runnable listener) {}
}
