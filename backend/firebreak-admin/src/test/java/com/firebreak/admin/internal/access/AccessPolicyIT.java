package com.firebreak.admin.internal.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.AccessPolicy;
import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.apikey.ApiKeyRepository;
import com.firebreak.admin.internal.apikey.ApiKeyService;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.common.Actor;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class AccessPolicyIT extends ApiIT {

    @Autowired AccessPolicy access;
    @Autowired ApiKeyService keys;
    @Autowired AccessCache cache;
    @Autowired ApiKeyRepository keyRepo;

    private static Actor user(UserRecord u) {
        return new Actor.UserActor(u.id());
    }

    @Test
    void capabilitiesFollowTheMatrixForEachRole() {
        UserRecord admin = signUpAdmin();
        for (OrgRole role : OrgRole.values()) {
            UserRecord u = role == OrgRole.ADMIN ? admin : activeUser(admin, role);
            for (Capability cap : Capability.values()) {
                assertThat(access.can(admin.orgId(), user(u), cap)).as(role + " " + cap)
                        .isEqualTo(PermissionMatrix.allowed(role, cap));
            }
            assertThat(access.roleOf(admin.orgId(), u.id())).isEqualTo(role);
        }
    }

    @Test
    void requireThrowsForbiddenWhenTheRoleLacksTheCapability() {
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        access.require(admin.orgId(), user(viewer), Capability.VIEW_INCIDENTS);
        assertThatThrownBy(() -> access.require(admin.orgId(), user(viewer), Capability.DECLARE_INCIDENT))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void aDeactivatedOrUnknownOrForeignUserHasNoCapabilities() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        UserRecord foreign = signUpAdmin();
        users.deactivate(admin.orgId(), user(admin), u.id());

        assertThat(access.can(admin.orgId(), user(u), Capability.VIEW_INCIDENTS)).isFalse();
        assertThatThrownBy(() -> access.roleOf(admin.orgId(), u.id())).isInstanceOf(NotFoundException.class);
        // an unknown id, and a real user asked about under another organisation
        assertThat(access.can(admin.orgId(), new Actor.UserActor(new UserId(UUID.randomUUID())), Capability.VIEW_INCIDENTS)).isFalse();
        assertThat(access.can(admin.orgId(), user(foreign), Capability.VIEW_INCIDENTS)).isFalse();
        assertThatThrownBy(() -> access.roleOf(admin.orgId(), foreign.id())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void anApiKeyActorActsWithTheRoleOfItsKeyInItsOwnOrganisationOnly() {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        var viewerKey = keys.create(admin.orgId(), user(admin), "viewer key", OrgRole.VIEWER, null).key();
        var adminKey = keys.create(admin.orgId(), user(admin), "admin key", OrgRole.ADMIN, null).key();
        Actor viewerActor = new Actor.IntegrationActor("api-key:" + viewerKey.id().value());
        Actor adminActor = new Actor.IntegrationActor("api-key:" + adminKey.id().value());

        assertThat(access.can(admin.orgId(), viewerActor, Capability.VIEW_INCIDENTS)).isTrue();
        assertThat(access.can(admin.orgId(), viewerActor, Capability.DECLARE_INCIDENT)).isFalse();
        assertThat(access.can(admin.orgId(), adminActor, Capability.MANAGE_API_KEYS)).isTrue();
        assertThat(access.can(other.orgId(), adminActor, Capability.VIEW_INCIDENTS)).isFalse();
    }

    @Test
    void revokedExpiredAndMalformedKeyActorsHaveNoCapabilities() {
        UserRecord admin = signUpAdmin();
        var key = keys.create(admin.orgId(), user(admin), "k", OrgRole.ADMIN, clock.instant().plus(Duration.ofMinutes(10))).key();
        Actor actor = new Actor.IntegrationActor("api-key:" + key.id().value());
        assertThat(access.can(admin.orgId(), actor, Capability.VIEW_INCIDENTS)).isTrue();

        clock.advance(Duration.ofMinutes(10));
        assertThat(access.can(admin.orgId(), actor, Capability.VIEW_INCIDENTS)).isFalse();

        var revoked = keys.create(admin.orgId(), user(admin), "r", OrgRole.ADMIN, null).key();
        keys.revoke(admin.orgId(), user(admin), revoked.id());
        assertThat(access.can(admin.orgId(), new Actor.IntegrationActor("api-key:" + revoked.id().value()), Capability.VIEW_INCIDENTS)).isFalse();

        assertThat(access.can(admin.orgId(), new Actor.IntegrationActor("api-key:not-a-uuid"), Capability.VIEW_INCIDENTS)).isFalse();
        assertThat(access.can(admin.orgId(), new Actor.IntegrationActor("slack"), Capability.VIEW_INCIDENTS)).isFalse();
    }

    @Test
    void aSystemActorHasNoOrgCapabilities() {
        UserRecord admin = signUpAdmin();
        for (Capability cap : Capability.values()) {
            assertThat(access.can(admin.orgId(), new Actor.SystemActor("scheduler"), cap)).isFalse();
        }
    }

    @Test
    void aRoleChangeIsSeenImmediatelyEvenWithAWarmCache() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        assertThat(access.can(admin.orgId(), user(u), Capability.DECLARE_INCIDENT)).isTrue(); // warms the cache

        users.changeRole(admin.orgId(), user(admin), u.id(), OrgRole.VIEWER, false);
        assertThat(access.can(admin.orgId(), user(u), Capability.DECLARE_INCIDENT)).isFalse();

        users.deactivate(admin.orgId(), user(admin), u.id());
        assertThat(access.can(admin.orgId(), user(u), Capability.VIEW_INCIDENTS)).isFalse();
        users.reactivate(admin.orgId(), user(admin), u.id(), false);
        assertThat(access.can(admin.orgId(), user(u), Capability.VIEW_INCIDENTS)).isTrue();
    }

    @Test
    void theCacheDropsEntriesAfterItsTimeLimit() {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        assertThat(access.can(admin.orgId(), user(u), Capability.DECLARE_INCIDENT)).isTrue();
        // a change that bypasses admin's events (another node, or a manual fix) shows up once the entry expires
        jdbc.sql("update app_user set org_role = 'VIEWER' where id = ?").params(u.id().value()).update();
        assertThat(access.can(admin.orgId(), user(u), Capability.DECLARE_INCIDENT)).isTrue();
        clock.advance(Duration.ofSeconds(6));
        assertThat(access.can(admin.orgId(), user(u), Capability.DECLARE_INCIDENT)).isFalse();
    }

    @Test
    void canActInIncidentUsesTheRoleOrAnOpenGrantAndIgnoresRestriction() {
        UserRecord admin = signUpAdmin();
        UserRecord responder = activeUser(admin, OrgRole.RESPONDER);
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        IncidentId inc = new IncidentId(UUID.randomUUID());
        IncidentId other = new IncidentId(UUID.randomUUID());
        OrgId org = admin.orgId();

        assertThat(access.canActInIncident(org, user(responder), inc)).isTrue();
        assertThat(access.canActInIncident(org, user(viewer), inc)).isFalse();

        // with a grant source: the viewer may act in that incident only
        var factory = new DefaultListableBeanFactory();
        factory.registerSingleton("grants", (GrantLookup) (o, u, i) -> u.equals(viewer.id()) && i.equals(inc));
        var withGrants = new AccessPolicyImpl(jdbc, cache, keyRepo, factory.getBeanProvider(GrantLookup.class), Clock.systemUTC());
        assertThat(withGrants.canActInIncident(org, user(viewer), inc)).isTrue();
        assertThat(withGrants.canActInIncident(org, user(viewer), other)).isFalse();

        // a grant never helps someone who is not an active user of the organisation
        users.deactivate(org, user(admin), viewer.id());
        assertThat(withGrants.canActInIncident(org, user(viewer), inc)).isFalse();
    }
}
