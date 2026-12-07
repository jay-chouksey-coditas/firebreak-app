package com.firebreak.app.stream;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Multi-node fan-out over PostgreSQL {@code LISTEN/NOTIFY} (decision K1), so MVP needs no new infrastructure.
 *
 * <p>{@link #publish} delivers to this node's listeners at once and sends a {@code NOTIFY} on channel
 * {@value #CHANNEL} for the other nodes. The relay publishes only after the business transaction has committed, so a
 * rolled-back change never notifies. Each node {@code LISTEN}s on a dedicated connection ({@link NotifyListenerLoop}),
 * ignores its own notifications (already delivered locally, so the publisher node delivers exactly once) and hands the
 * rest to its listeners, which apply the access filter themselves. Payloads carry ids only (see {@link NotifyPayload}).
 */
public class PostgresPushBroker implements PushBroker {

    public static final String CHANNEL = "firebreak_push";
    public static final String RECONNECT_COUNTER = "firebreak.push.listen.reconnects";

    private static final Logger LOG = LoggerFactory.getLogger(PostgresPushBroker.class);

    private final String nodeId = UUID.randomUUID().toString();
    private final JdbcClient jdbc;
    private final List<Consumer<PushMessage>> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> gapListeners = new CopyOnWriteArrayList<>();
    private final NotifyListenerLoop loop;

    public PostgresPushBroker(JdbcClient jdbc, MeterRegistry meters, String url, String user, String password) {
        this(jdbc, meters, () -> DriverManager.getConnection(url, user, password));
    }

    PostgresPushBroker(JdbcClient jdbc, MeterRegistry meters, NotifyListenerLoop.Connector connector) {
        this.jdbc = jdbc;
        Counter reconnects = Counter.builder(RECONNECT_COUNTER)
                .description("Times the push LISTEN connection was lost and re-established").register(meters);
        this.loop = new NotifyListenerLoop(CHANNEL, connector, this::onNotification,
                () -> gapListeners.forEach(Runnable::run), reconnects::increment);
    }

    public void start() {
        loop.start();
    }

    public void stop() {
        loop.stop();
    }

    String nodeId() {
        return nodeId;
    }

    boolean isListening() {
        return loop.isListening();
    }

    @Override
    public void publish(PushMessage message) {
        deliverLocally(message); // this node first: its own browsers never wait for the database
        String payload = NotifyPayload.encode(message, nodeId);
        jdbc.sql("select pg_notify(?, ?)").params(CHANNEL, payload).query((rs, n) -> n).list();
    }

    @Override
    public void subscribe(Consumer<PushMessage> localDelivery) {
        listeners.add(localDelivery);
    }

    @Override
    public void onGap(Runnable listener) {
        gapListeners.add(listener);
    }

    private void onNotification(String payload) {
        NotifyPayload.Decoded decoded;
        try {
            decoded = NotifyPayload.decode(payload);
        } catch (IllegalArgumentException e) {
            LOG.warn("Ignoring an unreadable push notification");
            return;
        }
        if (!nodeId.equals(decoded.nodeId())) {
            deliverLocally(decoded.message());
        }
    }

    private void deliverLocally(PushMessage message) {
        for (Consumer<PushMessage> listener : listeners) {
            try {
                listener.accept(message);
            } catch (RuntimeException e) {
                LOG.warn("A push listener failed for event {}", message.eventId(), e);
            }
        }
    }
}
