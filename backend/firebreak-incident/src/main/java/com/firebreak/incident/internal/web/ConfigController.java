package com.firebreak.incident.internal.web;

import com.firebreak.incident.api.IncidentTypeId;
import com.firebreak.incident.api.IncidentTypeService;
import com.firebreak.incident.api.IncidentTypeView;
import com.firebreak.incident.api.SaveIncidentType;
import com.firebreak.incident.api.SaveSeverity;
import com.firebreak.incident.api.SeverityId;
import com.firebreak.incident.api.SeverityService;
import com.firebreak.incident.api.SeverityView;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Severity definitions and incident types (FR-ADM-01). Reads: any org user; writes: Admin (enforced by the services). */
@RestController
@RequestMapping("/api/v1")
class ConfigController {

    private final SeverityService severities;
    private final IncidentTypeService types;

    ConfigController(SeverityService severities, IncidentTypeService types) {
        this.severities = severities;
        this.types = types;
    }

    @GetMapping("/severities")
    List<SeverityView> severities(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return severities.list(includeArchived);
    }

    @PostMapping("/severities")
    ResponseEntity<SeverityView> createSeverity(@RequestBody Requests.SeverityBody body) {
        SeverityView v = severities.create(severity(body));
        return ResponseEntity.created(URI.create("/api/v1/severities/" + v.id().value())).body(v);
    }

    @PutMapping("/severities/order")
    List<SeverityView> reorder(@RequestBody Requests.Order body) {
        if (body.order() == null) {
            throw Requests.invalid("order: is required");
        }
        return severities.reorder(body.order().stream().map(SeverityId::new).toList());
    }

    @PutMapping("/severities/{id}")
    SeverityView updateSeverity(@PathVariable UUID id, @RequestBody Requests.SeverityBody body) {
        return severities.update(new SeverityId(id), severity(body));
    }

    @PostMapping("/severities/{id}/archive")
    SeverityView archiveSeverity(@PathVariable UUID id) {
        return severities.archive(new SeverityId(id));
    }

    @GetMapping("/incident-types")
    List<IncidentTypeView> types(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return types.list(includeArchived);
    }

    @PostMapping("/incident-types")
    ResponseEntity<IncidentTypeView> createType(@RequestBody Requests.TypeBody body) {
        IncidentTypeView v = types.create(type(body));
        return ResponseEntity.created(URI.create("/api/v1/incident-types/" + v.id().value())).body(v);
    }

    @PutMapping("/incident-types/{id}")
    IncidentTypeView updateType(@PathVariable UUID id, @RequestBody Requests.TypeBody body) {
        return types.update(new IncidentTypeId(id), type(body));
    }

    @PostMapping("/incident-types/{id}/archive")
    IncidentTypeView archiveType(@PathVariable UUID id) {
        return types.archive(new IncidentTypeId(id));
    }

    private static SaveSeverity severity(Requests.SeverityBody b) {
        return new SaveSeverity(b.key(), b.name(), b.rank(), b.definition(), b.examples(), b.pirRequired());
    }

    private static SaveIncidentType type(Requests.TypeBody b) {
        return new SaveIncidentType(b.name(), b.description(), Requests.severity(b.defaultSeverityId()), b.defaultVisibility());
    }
}
