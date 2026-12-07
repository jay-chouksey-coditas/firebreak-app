package com.firebreak.people.internal.web;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.RoleAssignmentService;
import com.firebreak.people.api.RoleAssignmentView;
import com.firebreak.people.api.RoleDefinitionId;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Roles of one incident (specs 7). Access (404 for an incident the caller cannot see, 403 without edit rights) is decided by
 * the service through incident.api, so the answers are the same whichever way the incident is reached.
 */
@RestController
@RequestMapping("/api/v1/incidents/{incidentId}/roles")
class IncidentRolesController {

    record AssignRequest(UUID userId, String note) {
    }

    record HandoverRequest(UUID toUserId, String note) {
    }

    private final RoleAssignmentService roles;

    IncidentRolesController(RoleAssignmentService roles) {
        this.roles = roles;
    }

    @GetMapping
    List<RoleAssignmentView> current(@PathVariable UUID incidentId) {
        return roles.current(new IncidentId(incidentId));
    }

    @GetMapping("/history")
    List<RoleAssignmentView> history(@PathVariable UUID incidentId) {
        return roles.history(new IncidentId(incidentId));
    }

    @PutMapping("/{roleId}")
    RoleAssignmentView assign(@PathVariable UUID incidentId, @PathVariable UUID roleId, @RequestBody AssignRequest body) {
        if (body == null || body.userId() == null) {
            throw new ValidationException("Request is invalid", List.of("userId: required"));
        }
        return roles.assign(new IncidentId(incidentId), new RoleDefinitionId(roleId), new UserId(body.userId()), body.note());
    }

    @PostMapping("/{roleId}/handover")
    RoleAssignmentView handOver(@PathVariable UUID incidentId, @PathVariable UUID roleId, @RequestBody HandoverRequest body) {
        if (body == null || body.toUserId() == null) {
            throw new ValidationException("Request is invalid", List.of("toUserId: required"));
        }
        return roles.handOver(new IncidentId(incidentId), new RoleDefinitionId(roleId), new UserId(body.toUserId()), body.note());
    }

    @DeleteMapping("/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unassign(@PathVariable UUID incidentId, @PathVariable UUID roleId) {
        roles.unassign(new IncidentId(incidentId), new RoleDefinitionId(roleId));
    }
}
