package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OnCallScheduleRef;
import com.firebreak.admin.internal.user.TeamService;
import com.firebreak.common.TeamId;
import com.firebreak.common.UserId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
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
import tools.jackson.databind.JsonNode;

/** Teams: list, create, edit, members, archive (specs 7). Teams are archived, never deleted. */
@RestController
@RequestMapping("/api/v1/teams")
class TeamController {

    private final TeamService teams;

    TeamController(TeamService teams) {
        this.teams = teams;
    }

    @Authenticated
    @GetMapping
    List<Dtos.TeamDto> list(Caller caller, @RequestParam(defaultValue = "false") boolean includeArchived) {
        return teams.list(caller.org(), includeArchived).stream().map(Dtos.TeamDto::of).toList();
    }

    @Authenticated
    @GetMapping("/{teamId}")
    Dtos.TeamDto get(Caller caller, @PathVariable UUID teamId) {
        return Dtos.TeamDto.of(teams.get(caller.org(), new TeamId(teamId)));
    }

    /** A new team has no members yet, so leads and escalation contacts are set afterwards (PUT members, PATCH). */
    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Dtos.TeamDto create(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "onCallScheduleRef", "leadIds"));
        OnCallScheduleRef ref = b.has("onCallScheduleRef") && !b.isNull("onCallScheduleRef")
                ? Dtos.schedule(b.node("onCallScheduleRef")) : null;
        List<UserId> leads = ids(b.uuids("leadIds"));
        return Dtos.TeamDto.of(teams.create(caller.org(), caller.actor(), b.string("name"), ref, leads));
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PatchMapping("/{teamId}")
    Dtos.TeamDto patch(Caller caller, @PathVariable UUID teamId, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "onCallScheduleRef", "leadIds", "escalationContactIds"));
        boolean clear = b.isNull("onCallScheduleRef");
        OnCallScheduleRef ref = b.has("onCallScheduleRef") && !clear ? Dtos.schedule(b.node("onCallScheduleRef")) : null;
        var change = new TeamService.TeamUpdate(b.string("name"), ref, clear, ids(b.uuids("leadIds")),
                ids(b.uuids("escalationContactIds")));
        return Dtos.TeamDto.of(teams.update(caller.org(), caller.actor(), new TeamId(teamId), change));
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PutMapping("/{teamId}/members")
    Dtos.TeamDto members(Caller caller, @PathVariable UUID teamId, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("memberIds"));
        List<UserId> ids = ids(b.uuids("memberIds"));
        if (ids == null) {
            throw Body.bad("memberIds is required");
        }
        return Dtos.TeamDto.of(teams.setMembers(caller.org(), caller.actor(), new TeamId(teamId), ids));
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PostMapping("/{teamId}/archive")
    Dtos.TeamDto archive(Caller caller, @PathVariable UUID teamId) {
        return Dtos.TeamDto.of(teams.archive(caller.org(), caller.actor(), new TeamId(teamId)));
    }

    private static List<UserId> ids(List<UUID> raw) {
        return raw == null ? null : raw.stream().map(UserId::new).toList();
    }
}
