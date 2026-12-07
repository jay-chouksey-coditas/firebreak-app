package com.firebreak.catalog.internal.web;

import com.firebreak.catalog.api.CatalogAdmin;
import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.api.ServiceQuery;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Services of the catalog (specs 7). Rights are enforced by the catalog services, not here; this layer only resolves
 * the caller, parses the request and shapes the response. Writes that change an existing service need {@code If-Match}.
 */
@RestController
@RequestMapping("/api/v1")
class ServiceController {

    private final ServiceCatalog catalog;
    private final CatalogAdmin admin;
    private final CallerContext caller;

    ServiceController(ServiceCatalog catalog, CatalogAdmin admin, CallerContext caller) {
        this.catalog = catalog;
        this.admin = admin;
        this.caller = caller;
    }

    @GetMapping("/services")
    ServiceRequests.PageDto list(@RequestParam(name = "q", required = false) String q,
            @RequestParam(required = false) UUID teamId, @RequestParam(required = false) String tier,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + ServiceQuery.DEFAULT_SIZE) int size) {
        ServiceStatus st = null;
        if (status != null) {
            try {
                st = ServiceStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                throw ServiceRequests.invalid("status: must be ACTIVE or ARCHIVED");
            }
        }
        ServiceQuery query = new ServiceQuery(q, teamId == null ? null : new TeamId(teamId), Tier.parse(tier), st, page, size);
        return ServiceRequests.PageDto.of(catalog.search(caller.org(), query));
    }

    @GetMapping("/services/{serviceId}")
    ResponseEntity<ServiceRequests.ServiceDto> get(@PathVariable UUID serviceId) {
        return versioned(HttpStatus.OK, view(serviceId));
    }

    @GetMapping("/services/by-key/{key}")
    ResponseEntity<ServiceRequests.ServiceDto> byKey(@PathVariable String key) {
        ServiceView v = catalog.findByKey(caller.org(), key).orElseThrow(() -> new NotFoundException("Service not found"));
        return versioned(HttpStatus.OK, v);
    }

    @PostMapping("/services")
    ResponseEntity<ServiceRequests.ServiceDto> create(@RequestBody ServiceRequests.ServiceBody body) {
        ServiceView v = admin.create(caller.org(), caller.actor(), body.toDraft(), body.dependencies(), body.runbookDrafts());
        return ResponseEntity.created(URI.create("/api/v1/services/" + v.id().value()))
                .eTag("\"" + v.version() + "\"").body(ServiceRequests.ServiceDto.of(v));
    }

    @PutMapping("/services/{serviceId}")
    ResponseEntity<ServiceRequests.ServiceDto> update(@PathVariable UUID serviceId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch, @RequestBody ServiceRequests.ServiceBody body) {
        long version = CallerContext.ifMatch(ifMatch);
        ServiceView v = admin.update(caller.org(), caller.actor(), new ServiceId(serviceId), body.toDraft(), version);
        return versioned(HttpStatus.OK, v);
    }

    @PostMapping("/services/{serviceId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@PathVariable UUID serviceId) {
        admin.archive(caller.org(), caller.actor(), new ServiceId(serviceId));
    }

    @PostMapping("/services/{serviceId}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@PathVariable UUID serviceId) {
        admin.restore(caller.org(), caller.actor(), new ServiceId(serviceId));
    }

    @PutMapping("/services/{serviceId}/dependencies")
    ResponseEntity<ServiceRequests.ServiceDto> dependencies(@PathVariable UUID serviceId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestBody ServiceRequests.DependenciesBody body) {
        long version = CallerContext.ifMatch(ifMatch);
        admin.setDependencies(caller.org(), caller.actor(), new ServiceId(serviceId), body.ids(), version);
        return versioned(HttpStatus.OK, view(serviceId));
    }

    @GetMapping("/services/{serviceId}/runbooks")
    List<ServiceRequests.RunbookDto> runbooks(@PathVariable UUID serviceId) {
        view(serviceId);
        return catalog.runbooks(caller.org(), new ServiceId(serviceId)).stream().map(ServiceRequests.RunbookDto::of).toList();
    }

    @PutMapping("/services/{serviceId}/runbooks")
    ResponseEntity<ServiceRequests.ServiceDto> setRunbooks(@PathVariable UUID serviceId,
            @RequestHeader(name = "If-Match", required = false) String ifMatch,
            @RequestBody ServiceRequests.RunbooksBody body) {
        long version = CallerContext.ifMatch(ifMatch);
        admin.setRunbooks(caller.org(), caller.actor(), new ServiceId(serviceId), body.drafts(), version);
        return versioned(HttpStatus.OK, view(serviceId));
    }

    @GetMapping("/service-catalog/alert-match-rules")
    List<ServiceRequests.RulesDto> alertMatchRules() {
        return catalog.alertMatchRules(caller.org()).stream().map(ServiceRequests.RulesDto::of).toList();
    }

    private ServiceView view(UUID id) {
        return catalog.find(caller.org(), new ServiceId(id)).orElseThrow(() -> new NotFoundException("Service not found"));
    }

    private static ResponseEntity<ServiceRequests.ServiceDto> versioned(HttpStatus status, ServiceView v) {
        return ResponseEntity.status(status).eTag("\"" + v.version() + "\"").body(ServiceRequests.ServiceDto.of(v));
    }
}
