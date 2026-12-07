package com.firebreak.people.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.people.api.OnCallAnswer;
import com.firebreak.people.api.OnCallService;
import com.firebreak.people.internal.Caller;
import com.firebreak.people.internal.port.OrgAccessPort;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Who is on call, for a service, a team or the services of an incident (specs 7). The tool is read live; failures are never errors. */
@RestController
@RequestMapping("/api/v1")
class OnCallController {

    private final OnCallService onCall;
    private final OrgAccessPort access;
    private final Caller caller;

    OnCallController(OnCallService onCall, OrgAccessPort access, Caller caller) {
        this.onCall = onCall;
        this.access = access;
        this.caller = caller;
    }

    @GetMapping("/services/{serviceId}/on-call")
    OnCallAnswer service(@PathVariable UUID serviceId) {
        requireResponder();
        return onCall.forService(new ServiceId(serviceId));
    }

    @GetMapping("/teams/{teamId}/on-call")
    OnCallAnswer team(@PathVariable UUID teamId) {
        requireResponder();
        return onCall.forTeam(new TeamId(teamId));
    }

    @GetMapping("/incidents/{incidentId}/on-call")
    List<OnCallAnswer> incident(@PathVariable UUID incidentId) {
        return onCall.forIncident(new IncidentId(incidentId));
    }

    private void requireResponder() {
        if (!access.can(caller.org(), caller.actor(), Capability.ACT_IN_INCIDENT)) {
            throw new ForbiddenException("You do not have permission to look up on-call");
        }
    }
}
