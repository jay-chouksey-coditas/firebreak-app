package com.firebreak.app.stream;

import com.firebreak.app.security.FirebreakAuthentication;
import java.io.IOException;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * One browser connection. Messages that passed the access filter are queued (bounded) and written by this
 * connection's own virtual thread, so a slow browser delays only itself; if its queue fills up it is dropped, and the
 * browser reconnects and resyncs. The same thread sends heartbeats and, every heartbeat, re-checks the credential, so a
 * session that expired or a user who was deactivated is cut off within one heartbeat interval.
 */
final class Subscription {

    private static final Logger LOG = LoggerFactory.getLogger(Subscription.class);
    private static final int DEDUPE_WINDOW = 1024;

    private final FirebreakAuthentication caller;
    private final Set<Topic> topics;
    private final SseEmitter emitter;
    private static final Object RESYNC = new Object();

    private final BlockingQueue<Object> queue;
    private final Duration heartbeat;
    private final BooleanSupplier stillValid;
    private final Function<PushMessage, String> encoder;
    private final Runnable onClosed;
    private final Set<UUID> delivered = new LinkedHashSet<>();
    private volatile boolean closed;
    private Thread worker;

    Subscription(FirebreakAuthentication caller, Set<Topic> topics, SseEmitter emitter, int queueCapacity,
            Duration heartbeat, BooleanSupplier stillValid, Function<PushMessage, String> encoder, Runnable onClosed) {
        this.caller = caller;
        this.topics = Set.copyOf(topics);
        this.emitter = emitter;
        this.queue = new ArrayBlockingQueue<>(queueCapacity);
        this.heartbeat = heartbeat;
        this.stillValid = stillValid;
        this.encoder = encoder;
        this.onClosed = onClosed;
    }

    FirebreakAuthentication caller() {
        return caller;
    }

    Set<Topic> topics() {
        return topics;
    }

    boolean isClosed() {
        return closed;
    }

    void start(String name) {
        worker = Thread.ofVirtual().name(name).start(this::run);
    }

    /** Called from broker threads; never blocks. A full queue means a consumer that cannot keep up: drop it. */
    void offer(PushMessage message) {
        if (!closed && !queue.offer(message)) {
            LOG.warn("Dropping a stream connection that cannot keep up");
            close();
        }
    }

    /** Tells this browser to refetch what it shows (messages may have been missed). */
    void requestResync() {
        if (!closed && !queue.offer(RESYNC)) {
            close();
        }
    }

    void close() {
        if (closed) {
            return;
        }
        closed = true;
        onClosed.run();
        try {
            emitter.complete();
        } catch (RuntimeException e) {
            LOG.debug("Emitter was already finished", e);
        }
        if (worker != null && worker != Thread.currentThread()) {
            worker.interrupt();
        }
    }

    private void run() {
        try {
            // No replay in MVP (gap G6): a new connection starts with a resync so the client refetches what it shows.
            emitter.send(SseEmitter.event().name("resync").data("{}", MediaType.APPLICATION_JSON));
            while (!closed) {
                Object next = queue.poll(heartbeat.toMillis(), TimeUnit.MILLISECONDS);
                if (next == RESYNC) {
                    emitter.send(SseEmitter.event().name("resync").data("{}", MediaType.APPLICATION_JSON));
                } else if (next == null) {
                    if (!stillValid.getAsBoolean()) {
                        break;
                    }
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                } else if (next instanceof PushMessage message && remember(message.eventId())) {
                    emitter.send(SseEmitter.event().id(message.eventId().toString())
                            .data(encoder.apply(message), MediaType.APPLICATION_JSON));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException e) {
            LOG.debug("Stream connection ended: {}", e.toString());
        } finally {
            close();
        }
    }

    /** True the first time an event id is seen on this connection (one event may arrive on both its topics). */
    private boolean remember(UUID eventId) {
        if (!delivered.add(eventId)) {
            return false;
        }
        if (delivered.size() > DEDUPE_WINDOW) {
            Iterator<UUID> oldest = delivered.iterator();
            oldest.next();
            oldest.remove();
        }
        return true;
    }
}
