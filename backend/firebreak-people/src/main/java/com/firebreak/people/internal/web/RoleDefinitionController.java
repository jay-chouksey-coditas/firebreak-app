package com.firebreak.people.internal.web;

import com.firebreak.people.api.NewRoleDefinition;
import com.firebreak.people.api.RoleDefinition;
import com.firebreak.people.api.RoleDefinitionChanges;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.api.RoleDefinitionService;
import com.firebreak.people.internal.Caller;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Incident role definitions of the caller's organisation (specs 7). Rights are enforced by the service. */
@RestController
@RequestMapping("/api/v1/incident-roles")
class RoleDefinitionController {

    private final RoleDefinitionService roles;
    private final Caller caller;

    RoleDefinitionController(RoleDefinitionService roles, Caller caller) {
        this.roles = roles;
        this.caller = caller;
    }

    @GetMapping
    List<RoleDefinition> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return roles.list(caller.org(), includeArchived);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    RoleDefinition create(@RequestBody NewRoleDefinition body) {
        return roles.create(caller.org(), body);
    }

    @PutMapping("/{roleId}")
    RoleDefinition update(@PathVariable UUID roleId, @RequestBody RoleDefinitionChanges body) {
        return roles.update(new RoleDefinitionId(roleId), body);
    }

    @DeleteMapping("/{roleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@PathVariable UUID roleId) {
        roles.archive(new RoleDefinitionId(roleId));
    }
}
