package com.firebreak.catalog.internal.listeners;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.events.TeamArchived;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.ServiceUpdated;
import com.firebreak.catalog.internal.service.OwnerMissingService;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.TeamId;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-TEAM-001/002/004/020..022/040..046, EVT-020..022. The listener delegates to OwnerMissingService. */
class TeamArchivedListenerIT {

    private final CatalogFixture f = new CatalogFixture();
    private final TeamArchivedListener listener = new TeamArchivedListener(f.owners);

    private TeamArchived archived(com.firebreak.common.OrgId org, TeamId team) {
        return new TeamArchived(UUID.randomUUID(), org, Instant.now(f.clock), team);
    }

    @Test
    void flagsEveryServiceOfTheTeamAndPublishesUpdatedAndAudit() {
        ServiceView a = f.create("a");
        ServiceView b = f.create("b");
        ServiceView other = f.create(f.orgA, "c", "C", f.teamPlat);
        f.events.clear();

        listener.on(archived(f.orgA, f.teamPay));

        for (ServiceView v : new ServiceView[] {a, b}) {
            ServiceView now = f.reload(v);
            assertThat(now.ownerMissing()).isTrue();
            assertThat(now.owningTeamId()).isEqualTo(f.teamPay);
            assertThat(now.version()).isEqualTo(v.version() + 1);
        }
        assertThat(f.reload(other).ownerMissing()).isFalse();
        assertThat(f.reload(other).version()).isEqualTo(other.version());

        assertThat(f.events.of(ServiceUpdated.class)).hasSize(2).allSatisfy(e -> {
            assertThat(e.changedFields()).contains("ownerMissing");
            assertThat(e.actor()).isEqualTo(new Actor.SystemActor("catalog"));
        });
        assertThat(f.events.of(AuditEvent.class)).hasSize(2).allSatisfy(e -> {
            assertThat(e.before()).contains("\"ownerMissing\":false");
            assertThat(e.after()).contains("\"ownerMissing\":true");
        });
    }

    @Test
    void redeliveryAndUnknownOrOtherOrgTeamsDoNothing() {
        f.create("a");
        listener.on(archived(f.orgA, f.teamPay));
        f.events.clear();
        listener.on(archived(f.orgA, f.teamPay));
        listener.on(archived(f.orgA, new TeamId(UUID.randomUUID())));
        listener.on(archived(f.orgB, f.teamPay));
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void archivedServicesAreFlaggedSilently() {
        ServiceView a = f.create("a");
        f.admins.archive(f.orgA, f.admin, a.id());
        f.events.clear();
        listener.on(archived(f.orgA, f.teamPay));
        assertThat(f.reload(a).ownerMissing()).isTrue();
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void teamWithoutServicesIsFine() {
        listener.on(archived(f.orgA, f.teamPlat));
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void thousandServicesAreAllFlagged() {
        for (int i = 0; i < 1000; i++) {
            f.create(f.orgA, "s" + i, "Svc " + i, f.teamPay);
        }
        f.events.clear();
        assertThat(f.owners.flag(f.orgA, f.teamPay)).isEqualTo(1000);
        assertThat(f.events.of(ServiceUpdated.class)).hasSize(1000);
        assertThat(f.repo.findNotYetFlagged(f.orgA, f.teamPay)).isEmpty();
    }

    @Test
    void failureLeavesNoPartialStateAndRetrySucceeds() {
        f.create("a");
        f.create("b");
        f.events.clear();
        OwnerMissingService failing = new OwnerMissingService(f.repo, f.views, f.tx, event -> {
            throw new IllegalStateException("boom");
        }, f.clock, f.json);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> failing.flag(f.orgA, f.teamPay)).isInstanceOf(IllegalStateException.class);
        assertThat(f.repo.findNotYetFlagged(f.orgA, f.teamPay)).hasSize(2);

        listener.on(archived(f.orgA, f.teamPay));
        assertThat(f.repo.findNotYetFlagged(f.orgA, f.teamPay)).isEmpty();
    }
}
