package com.firebreak.app.stream;

import com.firebreak.app.security.BearerCredentials;
import com.firebreak.app.security.FirebreakAuthentication;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code GET /api/v1/stream?topics=incident:<id>,org:<id>}: live updates over Server-Sent Events (NFR-03).
 *
 * <ul>
 *   <li>Authentication is the security chain's (session token or API key); an anonymous call never gets here.
 *   <li>The topic set is fixed for the connection. Subscribing to a topic the caller may not see is accepted and simply
 *       stays silent: nothing confirms that the incident exists (STR-011, STR-013). A malformed topic is a 400.
 *   <li>No replay (gap G6): {@code Last-Event-ID} is ignored. Every new connection starts with a {@code resync} event, and
 *       the client refetches what it shows. Events are references (ids), not content; content is read through the REST
 *       API, which checks access again.
 *   <li>A comment heartbeat every 15 s keeps proxies from closing an idle stream. Proxies must not buffer the response
 *       ({@code X-Accel-Buffering: no} is set for nginx).
 * </ul>
 */
@RestController
class StreamController {

    static final int MAX_TOPICS = 50;

    private final SubscriptionRegistry registry;
    private final BearerCredentials credentials;

    StreamController(SubscriptionRegistry registry, BearerCredentials credentials) {
        this.registry = registry;
        this.credentials = credentials;
    }

    @GetMapping(path = "/api/v1/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@RequestParam(name = "topics", required = false) List<String> topicParams,
            HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof FirebreakAuthentication caller)) {
            throw new UnauthorizedException("Sign in to continue");
        }
        Set<Topic> topics = parseTopics(topicParams, caller);
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        String authorization = request.getHeader("Authorization");
        SseEmitter emitter = new SseEmitter(0L);
        registry.open(caller, topics, emitter, () -> credentials.resolve(authorization).isPresent());
        return emitter;
    }

    /** No topics means "my organisation". */
    static Set<Topic> parseTopics(List<String> params, FirebreakAuthentication caller) {
        Set<Topic> topics = new LinkedHashSet<>();
        if (params != null) {
            for (String param : params) {
                for (String text : param.split(",")) {
                    if (!text.isBlank()) {
                        topics.add(Topic.parse(text.strip()));
                    }
                }
            }
        }
        if (topics.isEmpty()) {
            topics.add(Topic.org(caller.orgId().value()));
        }
        if (topics.size() > MAX_TOPICS) {
            throw new ValidationException("Too many topics", List.of("topics: at most " + MAX_TOPICS + " per connection"));
        }
        return topics;
    }
}
