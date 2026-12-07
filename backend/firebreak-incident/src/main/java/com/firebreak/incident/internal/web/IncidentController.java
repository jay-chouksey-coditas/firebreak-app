package com.firebreak.incident.internal.web;

import com.firebreak.admin.api.Page;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.ServiceId;
import com.firebreak.common.UserId;
import com.firebreak.incident.api.AlertQueryService;
import com.firebreak.incident.api.AlertView;
import com.firebreak.incident.api.DeclareIncident;
import com.firebreak.incident.api.IncidentDeclarationService;
import com.firebreak.incident.api.IncidentFilter;
import com.firebreak.incident.api.IncidentLifecycleService;
import com.firebreak.incident.api.IncidentMemberView;
import com.firebreak.incident.api.IncidentMembershipService;
import com.firebreak.incident.api.IncidentQueryService;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentSummary;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.KeyTimestamps;
import com.firebreak.incident.api.MemberSource;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;

/**
 * The incident endpoints (specs 7). Rights, visibility and versions are enforced by the services, never here; this layer
 * parses the request and shapes the response.
 */
@RestController
@RequestMapping("/api/v1/incidents")
class IncidentController {

    static final int DEFAULT_PAGE_SIZE = 50;

    private final IncidentDeclarationService declaration;
    private final IncidentQueryService query;
    private final IncidentLifecycleService lifecycle;
    private final IncidentMembershipService membership;
    private final AlertQueryService alerts;

    IncidentController(IncidentDeclarationService declaration, IncidentQueryService query, IncidentLifecycleService lifecycle,
            IncidentMembershipService membership, AlertQueryService alerts) {
        this.declaration = declaration;
        this.query = query;
        this.lifecycle = lifecycle;
        this.membership = membership;
        this.alerts = alerts;
    }

    @PostMapping
    ResponseEntity<IncidentView> declare(@RequestBody Requests.Declare body) {
        if (body == null) {
            throw Requests.invalid("body: is required");
        }
        IncidentView v = declaration.declare(new DeclareIncident(body.title(), Requests.severity(body.severityId()),
                Requests.type(body.typeId()), Requests.services(body.services()), body.visibility(), body.detectedAt(),
                body.impactSummary(), body.declarer(), body.source()));
        return ResponseEntity.created(URI.create("/api/v1/incidents/" + v.id().value())).body(v);
    }

    @GetMapping
    Page<IncidentSummary> list(@RequestParam(required = false) IncidentState state, @RequestParam(required = false) UUID severityId,
            @RequestParam(required = false) UUID typeId, @RequestParam(required = false) UUID serviceId,
            @RequestParam(required = false) String q, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + DEFAULT_PAGE_SIZE) int size) {
        return query.list(new IncidentFilter(state, Requests.severity(severityId), Requests.type(typeId),
                Requests.id(serviceId, ServiceId::new), q), pageRequest(page, size));
    }

    @GetMapping("/{id}")
    IncidentView get(@PathVariable UUID id) {
        return query.get(new IncidentId(id));
    }

    @GetMapping("/by-number/{number}")
    IncidentView byNumber(@PathVariable String number) {
        long n;
        try {
            n = Long.parseLong(number);
        } catch (NumberFormatException e) {
            throw Requests.invalid("number: must be a whole number");
        }
        return query.findByNumber(n).orElseThrow(() -> new NotFoundException("Incident not found"));
    }

    @PatchMapping("/{id}")
    IncidentView details(@PathVariable UUID id, @RequestBody Requests.Details body) {
        return lifecycle.updateDetails(new IncidentId(id), body.title(), Requests.type(body.typeId()), Requests.version(body.version()));
    }

    @PostMapping("/{id}/transitions")
    IncidentView transition(@PathVariable UUID id, @RequestBody Requests.Transition body) {
        return lifecycle.transition(new IncidentId(id), body.to(), body.reason(), Boolean.TRUE.equals(body.falseAlarm()),
                Requests.version(body.version()));
    }

    @PostMapping("/{id}/close-without-pir")
    IncidentView closeWithoutPir(@PathVariable UUID id, @RequestBody Requests.CloseWithoutPir body) {
        return lifecycle.closeWithoutPir(new IncidentId(id), body.note(), Requests.version(body.version()));
    }

    @PutMapping("/{id}/severity")
    IncidentView severity(@PathVariable UUID id, @RequestBody Requests.Severity body) {
        return lifecycle.changeSeverity(new IncidentId(id), Requests.severity(body.severityId()), body.reason(),
                Requests.version(body.version()));
    }

    @PutMapping("/{id}/affected-services")
    IncidentView affectedServices(@PathVariable UUID id, @RequestBody Requests.AffectedServices body) {
        if (body.serviceIds() == null) {
            throw Requests.invalid("serviceIds: is required");
        }
        return lifecycle.setAffectedServices(new IncidentId(id), Requests.services(body.serviceIds()), Requests.version(body.version()));
    }

    @PutMapping("/{id}/visibility")
    IncidentView visibility(@PathVariable UUID id, @RequestBody Requests.VisibilityChange body) {
        return lifecycle.setVisibility(new IncidentId(id), body.visibility(), Requests.version(body.version()));
    }

    @PatchMapping("/{id}/timestamps")
    IncidentView timestamps(@PathVariable UUID id, @RequestBody Requests.Timestamps body) {
        Instant none = null;
        return lifecycle.correctTimestamps(new IncidentId(id),
                new KeyTimestamps(body.detectedAt(), none, body.mitigatedAt(), body.resolvedAt(), none), body.reason(),
                Requests.version(body.version()));
    }

    @GetMapping("/{id}/members")
    List<IncidentMemberView> members(@PathVariable UUID id) {
        return membership.members(new IncidentId(id));
    }

    @PostMapping("/{id}/members")
    @ResponseStatus(HttpStatus.CREATED)
    List<IncidentMemberView> invite(@PathVariable UUID id, @RequestBody Requests.Member body) {
        if (body.userId() == null) {
            throw Requests.invalid("userId: is required");
        }
        membership.addMember(new IncidentId(id), new UserId(body.userId()), MemberSource.INVITED);
        return membership.members(new IncidentId(id));
    }

    @DeleteMapping("/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@PathVariable UUID id, @PathVariable UUID userId) {
        membership.removeMember(new IncidentId(id), new UserId(userId));
    }

    @PostMapping("/by-number/{number}/break-glass")
    IncidentMemberView breakGlass(@PathVariable String number, @RequestBody Requests.BreakGlass body) {
        long n;
        try {
            n = Long.parseLong(number);
        } catch (NumberFormatException e) {
            throw Requests.invalid("number: must be a whole number");
        }
        return membership.breakGlassJoin(n, body == null ? null : body.reason());
    }

    @GetMapping("/{id}/alerts")
    List<AlertView> alerts(@PathVariable UUID id) {
        return alerts.alertsFor(new IncidentId(id));
    }

    static PageRequest pageRequest(int page, int size) {
        try {
            return new PageRequest(page, size);
        } catch (IllegalArgumentException e) {
            throw Requests.invalid("page, size: " + e.getMessage());
        }
    }
}
