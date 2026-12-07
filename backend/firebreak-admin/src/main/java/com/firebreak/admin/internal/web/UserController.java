package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.UserStatus;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.UserService;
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

/** Users: list, invite, edit, role, deactivate, reactivate (specs 7). Seat rules answer 409 with their own codes. */
@RestController
@RequestMapping("/api/v1/users")
class UserController {

    record UsersPage(List<Dtos.UserSummaryDto> items, String nextCursor) {}

    private final UserService users;

    UserController(UserService users) {
        this.users = users;
    }

    @Authenticated
    @GetMapping
    UsersPage list(Caller caller, @RequestParam(required = false) String query, @RequestParam(required = false) String role,
            @RequestParam(required = false) UUID teamId, @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer size) {
        OrgRole r = role == null ? null : Body.parseEnum("role", OrgRole.class, role);
        UserStatus s = status == null ? null : Body.parseEnum("status", UserStatus.class, status);
        var page = users.list(caller.org(), query, r, s, teamId == null ? null : new TeamId(teamId), cursor, size);
        return new UsersPage(page.items().stream().map(Dtos.UserSummaryDto::of).toList(), page.nextCursor());
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Dtos.UserDto invite(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "email", "orgRole", "acknowledgeSeatWarning"));
        UserRecord u = users.invite(caller.org(), caller.actor(), b.string("name"), b.string("email"),
                b.enumValue("orgRole", OrgRole.class), Boolean.TRUE.equals(b.bool("acknowledgeSeatWarning")));
        return Dtos.UserDto.of(u);
    }

    @Authenticated
    @GetMapping("/{userId}")
    Dtos.UserDto get(Caller caller, @PathVariable UUID userId) {
        return Dtos.UserDto.of(users.get(caller.org(), new UserId(userId)));
    }

    /** Name, contact methods, external ids and primary team. A field that is absent is left as it is. */
    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PatchMapping("/{userId}")
    Dtos.UserDto patch(Caller caller, @PathVariable UUID userId, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "contactMethods", "externalIds", "primaryTeamId"));
        UserId id = new UserId(userId);
        var change = new UserService.ProfileUpdate(b.string("name"),
                b.has("contactMethods") ? Dtos.contacts(b.node("contactMethods")) : null,
                b.has("externalIds") ? Dtos.externalIds(b.node("externalIds")) : null);
        UserRecord result = users.updateProfile(caller.org(), caller.actor(), id, change);
        if (b.has("primaryTeamId")) {
            UUID team = b.uuid("primaryTeamId");
            result = users.setPrimaryTeam(caller.org(), caller.actor(), id, team == null ? null : new TeamId(team));
        }
        return Dtos.UserDto.of(result);
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PutMapping("/{userId}/role")
    Dtos.UserDto role(Caller caller, @PathVariable UUID userId, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("orgRole", "acknowledgeSeatWarning"));
        return Dtos.UserDto.of(users.changeRole(caller.org(), caller.actor(), new UserId(userId),
                b.enumValue("orgRole", OrgRole.class), Boolean.TRUE.equals(b.bool("acknowledgeSeatWarning"))));
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PostMapping("/{userId}/deactivate")
    Dtos.UserDto deactivate(Caller caller, @PathVariable UUID userId) {
        return Dtos.UserDto.of(users.deactivate(caller.org(), caller.actor(), new UserId(userId)));
    }

    @Requires(Capability.MANAGE_USERS_TEAMS)
    @PostMapping("/{userId}/reactivate")
    Dtos.UserDto reactivate(Caller caller, @PathVariable UUID userId, @RequestBody(required = false) JsonNode json) {
        boolean ack = json != null && json.isObject()
                && Boolean.TRUE.equals(Body.of(json, Set.of("acknowledgeSeatWarning")).bool("acknowledgeSeatWarning"));
        return Dtos.UserDto.of(users.reactivate(caller.org(), caller.actor(), new UserId(userId), ack));
    }
}
