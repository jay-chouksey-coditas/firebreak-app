package com.firebreak.incident.internal.web;

import com.firebreak.admin.api.Page;
import com.firebreak.common.IncidentId;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.ReportProblem;
import com.firebreak.incident.api.TriageItemView;
import com.firebreak.incident.api.TriageService;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Report a problem, the triage inbox, and promote, merge and dismiss (specs 7). Rights are enforced by the service. */
@RestController
@RequestMapping("/api/v1/triage")
class TriageController {

    static final int DEFAULT_PAGE_SIZE = 25;

    private final TriageService triage;

    TriageController(TriageService triage) {
        this.triage = triage;
    }

    @PostMapping
    ResponseEntity<TriageItemView> report(@RequestBody Requests.Report body) {
        TriageItemView v = triage.report(new ReportProblem(body.title(), body.text(), Requests.services(body.serviceIds()),
                body.detectedAt(), null));
        return ResponseEntity.created(URI.create("/api/v1/triage/" + v.id().value())).body(v);
    }

    @GetMapping
    Page<TriageItemView> inbox(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "" + DEFAULT_PAGE_SIZE) int size) {
        return triage.listOpen(IncidentController.pageRequest(page, size));
    }

    @GetMapping("/{id}")
    TriageItemView get(@PathVariable UUID id) {
        return triage.get(new IncidentId(id));
    }

    @PostMapping("/{id}/promote")
    IncidentView promote(@PathVariable UUID id, @RequestBody Requests.Promote body) {
        return triage.promote(new IncidentId(id), Requests.severity(body.severityId()), body.title(), Requests.type(body.typeId()),
                body.visibility(), Requests.services(body.serviceIds()));
    }

    @PostMapping("/{id}/merge")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void merge(@PathVariable UUID id, @RequestBody Requests.Merge body) {
        triage.merge(new IncidentId(id), body.target());
    }

    @PostMapping("/{id}/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void dismiss(@PathVariable UUID id, @RequestBody Requests.Dismiss body) {
        triage.dismiss(new IncidentId(id), body.reason(), body.note());
    }
}
