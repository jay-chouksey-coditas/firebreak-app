package com.firebreak.app.stream;

import com.firebreak.app.security.FirebreakAuthentication;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every open browser connection on this node, indexed by topic. It is the local listener of the {@link PushBroker}:
 * each message goes to the connections subscribed to its topic that pass {@link StreamAccessFilter}.
 */
@Component
public class SubscriptionRegistry {

    /** What a browser receives for one event: ids and a reference, never the event content. */
    record Wire(String eventId, String topic, String type, String incidentId, String ref) {}

    private final StreamAccessFilter access;
    private final JsonMapper mapper;
    private final Duration heartbeat;
    private final int queueCapacity;
    private final Map<Topic, Set<Subscription>> byTopic = new ConcurrentHashMap<>();
    private final Set<Subscription> all = new CopyOnWriteArraySet<>();
    private final AtomicLong sequence = new AtomicLong();

    SubscriptionRegistry(PushBroker broker, StreamAccessFilter access, JsonMapper mapper,
            @Value("${firebreak.stream.heartbeat:15s}") Duration heartbeat,
            @Value("${firebreak.stream.queue-capacity:256}") int queueCapacity) {
        this.access = access;
        this.mapper = mapper;
        this.heartbeat = heartbeat;
        this.queueCapacity = queueCapacity;
        broker.subscribe(this::deliver);
        broker.onGap(this::resyncAll);
    }

    /** Opens a connection. {@code stillValid} is asked every heartbeat; false ends the connection. */
    Subscription open(FirebreakAuthentication caller, Set<Topic> topics, SseEmitter emitter, BooleanSupplier stillValid) {
        Subscription[] holder = new Subscription[1];
        Subscription subscription = new Subscription(caller, topics, emitter, queueCapacity, heartbeat, stillValid,
                this::encode, () -> remove(holder[0]));
        holder[0] = subscription;
        all.add(subscription);
        for (Topic topic : topics) {
            byTopic.computeIfAbsent(topic, t -> new CopyOnWriteArraySet<>()).add(subscription);
        }
        emitter.onCompletion(subscription::close);
        emitter.onTimeout(subscription::close);
        emitter.onError(e -> subscription.close());
        subscription.start("stream-" + sequence.incrementAndGet());
        return subscription;
    }

    private void remove(Subscription subscription) {
        all.remove(subscription);
        for (Topic topic : subscription.topics()) {
            Set<Subscription> set = byTopic.get(topic);
            if (set != null) {
                set.remove(subscription);
            }
        }
    }

    int openConnections() {
        return all.size();
    }

    /** Local delivery of a broker message: the access check runs per message and per connection. */
    void deliver(PushMessage message) {
        Set<Subscription> interested = byTopic.get(message.topic());
        if (interested == null) {
            return;
        }
        for (Subscription s : interested) {
            if (!s.isClosed() && access.mayReceive(s.caller(), message)) {
                s.offer(message);
            }
        }
    }

    /** After a gap in the message feed: every browser refetches. */
    void resyncAll() {
        all.forEach(Subscription::requestResync);
    }

    private String encode(PushMessage m) {
        return mapper.writeValueAsString(new Wire(m.eventId().toString(), m.topic().wire(), m.eventType(),
                m.incidentId() == null ? null : m.incidentId().toString(), m.payloadRef()));
    }

    @PreDestroy
    void closeAll() {
        all.forEach(Subscription::close);
    }
}
