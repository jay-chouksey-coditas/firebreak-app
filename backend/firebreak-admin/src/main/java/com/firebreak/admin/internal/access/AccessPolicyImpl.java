package com.firebreak.admin.internal.access;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.apikey.ApiKeyRepository;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Org-level access decisions. A user counts only while ACTIVE; an API key only while valid, and only in its own
 * organisation. {@code SystemActor} has no org capabilities (gap G-18: system components never act through RBAC).
 * Per-incident restriction is not checked here (specs 4).
 */
@Service
public class AccessPolicyImpl implements AccessPolicy {

    public static final String API_KEY_ACTOR_PREFIX = "api-key:";

    private final JdbcClient jdbc;
    private final AccessCache cache;
    private final ApiKeyRepository apiKeys;
    private final ObjectProvider<GrantLookup> grants;
    private final Clock clock;

    AccessPolicyImpl(JdbcClient jdbc, AccessCache cache, ApiKeyRepository apiKeys, ObjectProvider<GrantLookup> grants,
            Clock clock) {
        this.jdbc = jdbc;
        this.cache = cache;
        this.apiKeys = apiKeys;
        this.grants = grants;
        this.clock = clock;
    }

    /** The role of an ACTIVE user. @throws NotFoundException for an unknown, other-organisation or non-active user */
    @Override
    public OrgRole roleOf(OrgId org, UserId user) {
        return activeRole(org, user).orElseThrow(() -> new NotFoundException("User not found"));
    }

    @Override
    public boolean can(OrgId org, Actor actor, Capability cap) {
        return roleFor(org, actor).map(role -> PermissionMatrix.allowed(role, cap)).orElse(false);
    }

    @Override
    public void require(OrgId org, Actor actor, Capability cap) {
        if (!can(org, actor, cap)) {
            throw new ForbiddenException("You do not have permission to do this");
        }
    }

    @Override
    public boolean canActInIncident(OrgId org, Actor actor, IncidentId incident) {
        if (can(org, actor, Capability.ACT_IN_INCIDENT)) {
            return true;
        }
        if (actor instanceof Actor.UserActor u && activeRole(org, u.userId()).isPresent()) {
            GrantLookup lookup = grants.getIfAvailable();
            return lookup != null && lookup.hasOpenGrant(org, u.userId(), incident);
        }
        return false;
    }

    /** The role the actor acts with in this organisation, if any. */
    public Optional<OrgRole> roleFor(OrgId org, Actor actor) {
        return switch (actor) {
            case Actor.UserActor u -> activeRole(org, u.userId());
            case Actor.IntegrationActor i -> apiKeyRole(org, i);
            case Actor.SystemActor s -> Optional.empty();
        };
    }

    private Optional<OrgRole> activeRole(OrgId org, UserId user) {
        return cache.activeRole(org, user, () -> jdbc
                .sql("select org_role from app_user where id = ? and org_id = ? and status = 'ACTIVE'")
                .params(user.value(), org.value()).query((rs, n) -> OrgRole.valueOf(rs.getString(1))).optional());
    }

    private Optional<OrgRole> apiKeyRole(OrgId org, Actor.IntegrationActor actor) {
        String source = actor.source();
        if (!source.startsWith(API_KEY_ACTOR_PREFIX)) {
            return Optional.empty();
        }
        try {
            ApiKeyId id = new ApiKeyId(UUID.fromString(source.substring(API_KEY_ACTOR_PREFIX.length())));
            Instant now = Instant.now(clock);
            return apiKeys.findAny(id).filter(k -> k.orgId().equals(org) && k.validAt(now)).map(k -> k.role());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
