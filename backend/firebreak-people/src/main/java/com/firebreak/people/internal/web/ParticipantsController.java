package com.firebreak.people.internal.web;

import com.firebreak.common.IncidentId;
import com.firebreak.common.UnauthorizedException;
import com.firebreak.common.UserId;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.ParticipantService;
import com.firebreak.people.api.ParticipantView;
import com.firebreak.people.internal.Caller;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Participants of an incident; a person joins and leaves for themselves (specs 7). Viewers join without edit rights (G-16). */
@RestController
@RequestMapping("/api/v1/incidents/{incidentId}/participants")
class ParticipantsController {

    private final ParticipantService participants;
    private final Caller caller;

    ParticipantsController(ParticipantService participants, Caller caller) {
        this.participants = participants;
        this.caller = caller;
    }

    @GetMapping
    List<ParticipantView> list(@PathVariable UUID incidentId) {
        return participants.list(new IncidentId(incidentId));
    }

    @PostMapping("/me")
    @ResponseStatus(HttpStatus.CREATED)
    ParticipantView join(@PathVariable UUID incidentId) {
        return participants.join(new IncidentId(incidentId), me(), JoinSource.SELF);
    }

    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@PathVariable UUID incidentId) {
        participants.leave(new IncidentId(incidentId), me());
    }

    private UserId me() {
        return caller.user().orElseThrow(() -> new UnauthorizedException("Sign in as a person to join an incident"));
    }
}
