package com.firebreak.admin.internal.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.ApiKeyAuthenticator;
import com.firebreak.admin.api.ApiKeyId;
import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.events.ApiKeyCreated;
import com.firebreak.admin.api.events.ApiKeyRevoked;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.ValidationException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ApiKeyServiceIT extends ApiIT {

    @Autowired ApiKeyService keys;
    @Autowired ApiKeyAuthenticator authenticator;

    private Actor actor(UserRecord u) {
        return new Actor.UserActor(u.id());
    }

    @Test
    void createReturnsTheSecretOnceAndOnlyAHashIsStored() {
        UserRecord admin = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.RESPONDER, null);

        assertThat(created.rawKey()).matches("fbk_[a-z0-9]{8}_.{20,}");
        assertThat(created.rawKey()).startsWith("fbk_" + created.key().prefix() + "_");
        assertThat(keys.list(admin.orgId())).extracting(ApiKeyRecord::id).containsExactly(created.key().id());
        // nothing readable holds the secret
        String secret = created.rawKey().substring(13);
        var stored = jdbc.sql("select secret_hash, name, prefix from api_key where id = ?").params(created.key().id().value())
                .query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3)).single();
        assertThat(stored).doesNotContain(secret).doesNotContain(created.rawKey());
        assertThat(stored.split("\\|")[0]).hasSize(64);
    }

    @Test
    void aValidKeyAuthenticatesToItsOrganisationAndRole() {
        UserRecord admin = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.VIEWER, null);
        var principal = authenticator.authenticate(created.rawKey());
        assertThat(principal).isPresent();
        assertThat(principal.get().orgId()).isEqualTo(admin.orgId());
        assertThat(principal.get().apiKeyId()).isEqualTo(created.key().id());
        assertThat(principal.get().role()).isEqualTo(OrgRole.VIEWER);
        assertThat(keys.get(admin.orgId(), created.key().id()).lastUsedAt()).isEqualTo(clock.instant());
    }

    @Test
    void unknownMalformedAndWrongSecretKeysGiveAnEmptyAnswer() {
        UserRecord admin = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.ADMIN, null);
        String wrongSecret = created.rawKey().substring(0, 13) + "x" + created.rawKey().substring(14);
        for (String bad : new String[] {null, "", "fbk_", "garbage", "fbk_abcdefgh", "fbk_abcdefgh_", "fbk_abcdefgh_secret",
                wrongSecret, "Bearer " + created.rawKey(), created.rawKey().toUpperCase()}) {
            assertThat(authenticator.authenticate(bad)).as(String.valueOf(bad)).isEmpty();
        }
    }

    @Test
    void revokeIsSoftAndIdempotentAndStopsAuthentication() {
        UserRecord admin = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.ADMIN, null);
        events.clear();

        var revoked = keys.revoke(admin.orgId(), actor(admin), created.key().id());
        assertThat(revoked.revokedAt()).isEqualTo(clock.instant());
        assertThat(authenticator.authenticate(created.rawKey())).isEmpty();
        assertThat(keys.list(admin.orgId())).hasSize(1); // soft: still listed
        assertThat(events.of(ApiKeyRevoked.class)).hasSize(1);

        keys.revoke(admin.orgId(), actor(admin), created.key().id()); // again: no error, nothing new
        assertThat(events.of(ApiKeyRevoked.class)).hasSize(1);
        assertThat(events.of(AuditEvent.class)).hasSize(1);
    }

    @Test
    void aKeyExpiresAtExactlyItsExpiryTime() {
        UserRecord admin = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "short", OrgRole.ADMIN, clock.instant().plus(Duration.ofMinutes(10)));
        clock.advance(Duration.ofMinutes(10).minusSeconds(1));
        assertThat(authenticator.authenticate(created.rawKey())).isPresent();
        clock.advance(Duration.ofSeconds(1));
        assertThat(authenticator.authenticate(created.rawKey())).isEmpty();
    }

    @Test
    void validatesNameRoleAndExpiry() {
        UserRecord admin = signUpAdmin();
        assertThatThrownBy(() -> keys.create(admin.orgId(), actor(admin), "  ", OrgRole.ADMIN, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> keys.create(admin.orgId(), actor(admin), "x".repeat(101), OrgRole.ADMIN, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> keys.create(admin.orgId(), actor(admin), "ok", null, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> keys.create(admin.orgId(), actor(admin), "ok", OrgRole.ADMIN, clock.instant()))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> keys.create(admin.orgId(), actor(admin), "ok", OrgRole.ADMIN, clock.instant().minusSeconds(1)))
                .isInstanceOf(ValidationException.class);
        assertThat(keys.list(admin.orgId())).isEmpty();
        // duplicate and unicode names are fine
        keys.create(admin.orgId(), actor(admin), "CI ❤", OrgRole.ADMIN, null);
        keys.create(admin.orgId(), actor(admin), "CI ❤", OrgRole.ADMIN, null);
        assertThat(keys.list(admin.orgId())).hasSize(2);
    }

    @Test
    void keysAreScopedToTheirOrganisation() {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.ADMIN, null);
        assertThat(keys.list(other.orgId())).isEmpty();
        assertThatThrownBy(() -> keys.get(other.orgId(), created.key().id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> keys.revoke(other.orgId(), actor(other), created.key().id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> keys.revoke(admin.orgId(), actor(admin), new ApiKeyId(UUID.randomUUID()))).isInstanceOf(NotFoundException.class);
        assertThat(authenticator.authenticate(created.rawKey())).isPresent(); // the foreign revoke did nothing
    }

    @Test
    void keysNeverUseSeatsWhateverTheirRole() {
        UserRecord admin = signUpAdmin();
        int before = users.seats(admin.orgId()).used();
        for (OrgRole role : OrgRole.values()) {
            keys.create(admin.orgId(), actor(admin), "k " + role, role, null);
        }
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(before);
    }

    @Test
    void aKeyKeepsWorkingWhenItsCreatorIsDeactivated() {
        UserRecord admin = signUpAdmin();
        UserRecord creator = activeUser(admin, OrgRole.ADMIN);
        var created = keys.create(admin.orgId(), actor(creator), "CI", OrgRole.RESPONDER, null);
        users.deactivate(admin.orgId(), actor(admin), creator.id());
        assertThat(authenticator.authenticate(created.rawKey())).isPresent();
    }

    @Test
    void eventsAndAuditCarryNoSecret() {
        UserRecord admin = signUpAdmin();
        events.clear();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.ADMIN, null);
        var ev = events.of(ApiKeyCreated.class);
        assertThat(ev).hasSize(1);
        assertThat(ev.get(0).toString()).doesNotContain(created.rawKey().substring(13));
        var audit = events.of(AuditEvent.class);
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).after()).doesNotContain(created.rawKey().substring(13)).contains(created.key().prefix());
        assertThat(audit.get(0).entityType()).isEqualTo("ApiKey");
    }

    @Test
    void repeatedWrongSecretsBlockThePrefixForAMinute() {
        UserRecord admin = signUpAdmin();
        var created = keys.create(admin.orgId(), actor(admin), "CI", OrgRole.ADMIN, null);
        String bad = created.rawKey().substring(0, 13) + "wrong-secret-wrong-secret";
        for (int i = 0; i < ApiKeyAuthenticatorImpl.MAX_FAILURES_PER_MINUTE; i++) {
            assertThat(authenticator.authenticate(bad)).isEmpty();
        }
        assertThat(authenticator.authenticate(created.rawKey())).isEmpty(); // blocked, fail closed
        clock.advance(Duration.ofMinutes(1));
        assertThat(authenticator.authenticate(created.rawKey())).isPresent();
    }
}
