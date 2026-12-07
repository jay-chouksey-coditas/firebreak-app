package com.firebreak.app.stream;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.function.Consumer;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Holds one dedicated (not pooled) database connection that {@code LISTEN}s on the push channel and hands every
 * notification to {@code onPayload}. If the connection is lost it reconnects with backoff (1 s doubling to 30 s) and
 * reports a gap, because notifications sent meanwhile are gone; browsers recover through a resync (gap G6).
 * Never fails startup: with the database down it keeps retrying (NFR-02).
 */
final class NotifyListenerLoop {

    interface Connector {
        Connection connect() throws SQLException;
    }

    private static final Logger LOG = LoggerFactory.getLogger(NotifyListenerLoop.class);
    static final long INITIAL_BACKOFF_MS = 1_000;
    static final long MAX_BACKOFF_MS = 30_000;

    private final String channel;
    private final Connector connector;
    private final Consumer<String> onPayload;
    private final Runnable onGap;
    private final Runnable onReconnectAttempt;
    private final long initialBackoffMs;
    private volatile boolean running;
    private volatile boolean listening;
    private Thread thread;

    NotifyListenerLoop(String channel, Connector connector, Consumer<String> onPayload, Runnable onGap,
            Runnable onReconnectAttempt) {
        this(channel, connector, onPayload, onGap, onReconnectAttempt, INITIAL_BACKOFF_MS);
    }

    NotifyListenerLoop(String channel, Connector connector, Consumer<String> onPayload, Runnable onGap,
            Runnable onReconnectAttempt, long initialBackoffMs) {
        this.channel = channel;
        this.connector = connector;
        this.onPayload = onPayload;
        this.onGap = onGap;
        this.onReconnectAttempt = onReconnectAttempt;
        this.initialBackoffMs = initialBackoffMs;
    }

    void start() {
        running = true;
        thread = new Thread(this::run, "push-listen");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    boolean isListening() {
        return listening;
    }

    private void run() {
        long backoff = initialBackoffMs;
        boolean everConnected = false;
        while (running) {
            try (Connection connection = connector.connect()) {
                try (Statement st = connection.createStatement()) {
                    st.execute("LISTEN " + channel);
                }
                if (everConnected) {
                    LOG.warn("Push listener reconnected; notifications sent while it was away are lost, clients will resync");
                    onGap.run();
                }
                everConnected = true;
                listening = true;
                backoff = initialBackoffMs;
                PGConnection pg = connection.unwrap(PGConnection.class);
                while (running) {
                    PGNotification[] notifications = pg.getNotifications(1_000);
                    if (notifications != null) {
                        for (PGNotification n : notifications) {
                            deliver(n.getParameter());
                        }
                    }
                }
            } catch (SQLException | RuntimeException e) {
                if (!running) {
                    break;
                }
                LOG.warn("Push listener lost its database connection ({}); retrying in {} ms", e.getMessage(), backoff);
            } finally {
                listening = false;
            }
            if (!running) {
                break;
            }
            onReconnectAttempt.run();
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
        }
    }

    private void deliver(String payload) {
        try {
            onPayload.accept(payload);
        } catch (RuntimeException e) {
            LOG.warn("Ignoring a push notification that could not be handled", e);
        }
    }
}
