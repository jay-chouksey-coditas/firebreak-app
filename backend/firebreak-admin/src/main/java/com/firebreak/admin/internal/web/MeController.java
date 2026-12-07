package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.internal.access.PermissionMatrix;
import com.firebreak.admin.internal.user.UserService;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** The caller's own profile, role and capabilities; own name and contact methods can be edited (specs 7). */
@RestController
@RequestMapping("/api/v1/me")
class MeController {

    record MeDto(Dtos.UserDto user, String orgRole, List<Capability> capabilities) {}

    private final UserService users;

    MeController(UserService users) {
        this.users = users;
    }

    /** {@code user} is null for an API key, which has a role but no profile. */
    @Authenticated(enrolmentAllowed = true)
    @GetMapping
    MeDto me(Caller caller) {
        var caps = PermissionMatrix.capabilitiesOf(caller.role()).stream().sorted().toList();
        Dtos.UserDto user = caller.userId() == null ? null : Dtos.UserDto.of(users.get(caller.org(), caller.userId()));
        return new MeDto(user, caller.role().name(), caps);
    }

    /** Everyone may edit their own name and contact methods (EDIT_OWN_PROFILE); an API key has no profile. */
    @Requires(Capability.EDIT_OWN_PROFILE)
    @PatchMapping
    Dtos.UserDto patch(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "contactMethods"));
        var change = new UserService.ProfileUpdate(b.string("name"),
                b.has("contactMethods") ? Dtos.contacts(b.node("contactMethods")) : null, null);
        return Dtos.UserDto.of(users.updateProfile(caller.org(), caller.actor(), caller.requireUser(), change));
    }
}
