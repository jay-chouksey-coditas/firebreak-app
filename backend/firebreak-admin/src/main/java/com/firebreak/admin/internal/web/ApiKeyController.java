package com.firebreak.admin.internal.web;

import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.apikey.ApiKeyService;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** API keys (FR-ADM-05). The secret appears only in the response to {@code POST}; lists never carry it. */
@RestController
@RequestMapping("/api/v1/api-keys")
class ApiKeyController {

    record CreatedDto(Dtos.ApiKeyDto key, String secret) {}

    private final ApiKeyService keys;

    ApiKeyController(ApiKeyService keys) {
        this.keys = keys;
    }

    @Requires(Capability.MANAGE_API_KEYS)
    @GetMapping
    List<Dtos.ApiKeyDto> list(Caller caller) {
        return keys.list(caller.org()).stream().map(Dtos.ApiKeyDto::of).toList();
    }

    @Requires(Capability.MANAGE_API_KEYS)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedDto create(Caller caller, @RequestBody JsonNode json) {
        Body b = Body.of(json, Set.of("name", "role", "expiresAt"));
        var created = keys.create(caller.org(), caller.actor(), b.string("name"), b.enumValue("role", OrgRole.class),
                b.instant("expiresAt"));
        return new CreatedDto(Dtos.ApiKeyDto.of(created.key()), created.rawKey());
    }

    /** Revokes (softly). Revoking a revoked key is fine and changes nothing. */
    @Requires(Capability.MANAGE_API_KEYS)
    @DeleteMapping("/{apiKeyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(Caller caller, @PathVariable UUID apiKeyId) {
        keys.revoke(caller.org(), caller.actor(), new ApiKeyId(apiKeyId));
    }
}
