package com.firebreak.people.internal.web;

import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageId;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.TargetType;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.paging.AckTokenService;
import com.firebreak.people.internal.paging.PageRow;
import com.firebreak.people.internal.paging.PagingServiceImpl;
import com.firebreak.people.internal.port.IncidentPort;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pages of an incident and acknowledgements (specs 7). A page of another incident answers 404 like an unknown one. The
 * acknowledgement works with a session, or without one through the signed token of the link (401 bad token, 410 expired,
 * 403 token of another page); either way no incident title is in the answer.
 */
@RestController
@RequestMapping("/api/v1")
class PagesController {

    record PageRequest(String targetType, UUID targetId, String message, List<String> channels) {
    }

    record AckRequest(String token) {
    }

    private final PagingServiceImpl paging;
    private final AckTokenService tokens;
    private final IncidentPort incidents;
    private final Caller caller;

    PagesController(PagingServiceImpl paging, AckTokenService tokens, IncidentPort incidents, Caller caller) {
        this.paging = paging;
        this.tokens = tokens;
        this.incidents = incidents;
        this.caller = caller;
    }

    @PostMapping("/incidents/{incidentId}/pages")
    @ResponseStatus(HttpStatus.CREATED)
    PageView page(@PathVariable UUID incidentId, @RequestBody PageRequest body) {
        if (body == null || body.targetType() == null || body.targetId() == null) {
            throw new ValidationException("Request is invalid", List.of("targetType and targetId: required"));
        }
        TargetType type;
        try {
            type = TargetType.valueOf(body.targetType());
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Request is invalid", List.of("targetType: must be PERSON, TEAM or SERVICE"));
        }
        return paging.page(new IncidentId(incidentId), new PageTarget(type, body.targetId()), new PageOptions(body.message(), channels(body.channels())));
    }

    @GetMapping("/incidents/{incidentId}/pages")
    List<PageView> list(@PathVariable UUID incidentId) {
        return paging.list(new IncidentId(incidentId));
    }

    @PostMapping("/incidents/{incidentId}/pages/{pageId}/cancel")
    PageView cancel(@PathVariable UUID incidentId, @PathVariable UUID pageId) {
        IncidentId incident = new IncidentId(incidentId);
        incidents.requireView(incident);
        PageRow row = paging.find(new PageId(pageId)).filter(r -> r.incident().equals(incident)).orElseThrow(() -> new NotFoundException("Page not found"));
        paging.cancel(row.id());
        return paging.viewOf(paging.find(row.id()).orElse(row));
    }

    /** From the web UI (session) or from the link of an SMS, push or mail (token, no session). */
    @PostMapping({"/pages/{pageId}/acknowledge"})
    PageView acknowledge(@PathVariable UUID pageId, @RequestParam(required = false) String token, @RequestBody(required = false) AckRequest body) {
        String given = token != null ? token : body == null ? null : body.token();
        if (given != null && !given.isBlank()) {
            return viaToken(pageId, given);
        }
        if (!caller.present()) {
            throw new UnauthorizedException("Sign in to acknowledge this page");
        }
        return paging.acknowledge(new PageId(pageId), caller.user().orElseThrow(() -> new ForbiddenException("Only a person can acknowledge a page")),
                AckSource.WEB);
    }

    /**
     * The link in the message points here. It needs no session: the token proves who the recipient is. Listed in the app's
     * public endpoints (path variable named like the pattern the chain uses).
     */
    @Public
    @PostMapping("/pages/{token}/ack")
    PageView acknowledgeByLink(@PathVariable("token") UUID pageId, @RequestParam String token) {
        return viaToken(pageId, token);
    }

    private PageView viaToken(UUID pageId, String token) {
        AckTokenService.Claims claims = tokens.verify(token);
        if (!claims.page().value().equals(pageId)) {
            throw new ForbiddenException("This link is for another page");
        }
        return paging.acknowledge(claims.page(), claims.user(), AckSource.LINK);
    }

    private static List<PageChannel> channels(List<String> names) {
        if (names == null) {
            return null;
        }
        List<PageChannel> out = new ArrayList<>();
        for (String n : names) {
            try {
                out.add(PageChannel.valueOf(n));
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new ValidationException("Request is invalid", List.of("channels: unknown channel " + n));
            }
        }
        return out;
    }
}
