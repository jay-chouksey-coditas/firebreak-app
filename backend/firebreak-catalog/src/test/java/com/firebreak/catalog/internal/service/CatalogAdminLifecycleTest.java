package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.CatalogAdmin;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.ServiceArchived;
import com.firebreak.catalog.api.events.ServiceRestored;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.ServiceId;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-LIFE-001..007/020..023/040..046, AUD-003/009, EVT-004/005. */
class CatalogAdminLifecycleTest {

    private final CatalogFixture f = new CatalogFixture();

    @Test
    void archiveAndRestorePublishEventsAndAudit() {
        ServiceView v = f.create("a");
        f.events.clear();
        f.admins.archive(f.orgA, f.admin, v.id());
        assertThat(f.events.of(ServiceArchived.class)).hasSize(1);
        AuditEvent audit = f.events.of(AuditEvent.class).get(0);
        assertThat(audit.action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(audit.before()).contains("\"status\":\"ACTIVE\"");
        assertThat(audit.after()).contains("\"status\":\"ARCHIVED\"");
        assertThat(f.catalog.isActive(f.orgA, v.id())).isFalse();
        assertThat(f.catalog.find(f.orgA, v.id())).isPresent();

        f.events.clear();
        f.admins.restore(f.orgA, f.admin, v.id());
        assertThat(f.events.of(ServiceRestored.class)).hasSize(1);
        ServiceView back = f.reload(v);
        assertThat(back.status()).isEqualTo(ServiceStatus.ACTIVE);
        assertThat(back.id()).isEqualTo(v.id());
        assertThat(back.key()).isEqualTo("a");
        assertThat(back.version()).isEqualTo(v.version() + 2);
    }

    @Test
    void archiveAndRestoreAreIdempotent() {
        ServiceView v = f.create("a");
        f.admins.restore(f.orgA, f.admin, v.id());
        f.admins.archive(f.orgA, f.admin, v.id());
        f.events.clear();
        f.admins.archive(f.orgA, f.admin, v.id());
        assertThat(f.events.all()).isEmpty();
        f.admins.restore(f.orgA, f.admin, v.id());
        f.events.clear();
        f.admins.restore(f.orgA, f.admin, v.id());
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void restoreChecksNameAgainstActiveServices() {
        ServiceView a = f.create(f.orgA, "a", "Shared Name", f.teamPay);
        f.admins.archive(f.orgA, f.admin, a.id());
        ServiceView b = f.create(f.orgA, "b", "shared name", f.teamPay);
        f.events.clear();
        assertThatThrownBy(() -> f.admins.restore(f.orgA, f.admin, a.id())).isInstanceOf(ConflictException.class);
        assertThat(f.reload(a).status()).isEqualTo(ServiceStatus.ARCHIVED);
        assertThat(f.events.all()).isEmpty();

        // an archived holder of the name does not block
        f.admins.archive(f.orgA, f.admin, b.id());
        f.admins.restore(f.orgA, f.admin, a.id());
        assertThat(f.reload(a).status()).isEqualTo(ServiceStatus.ACTIVE);
    }

    @Test
    void edgesAndOwnerMissingSurviveArchive() {
        ServiceView a = f.create("a");
        ServiceView b = f.create("b");
        f.admins.setDependencies(f.orgA, f.admin, a.id(), Set.of(b.id()), 0);
        f.directory.archiveTeam(f.orgA, f.teamPay);
        f.owners.flag(f.orgA, f.teamPay);
        f.admins.archive(f.orgA, f.admin, a.id());
        f.admins.restore(f.orgA, f.admin, a.id());
        ServiceView back = f.reload(a);
        assertThat(back.dependsOn()).containsExactly(b.id());
        assertThat(back.ownerMissing()).isTrue();
    }

    @Test
    void noDeleteExistsAndNoDeletedAudit() {
        List<String> names = Arrays.stream(CatalogAdmin.class.getMethods()).map(Method::getName).toList();
        assertThat(names).noneMatch(n -> n.toLowerCase().contains("delete") || n.toLowerCase().contains("remove"));
        ServiceView v = f.create("a");
        f.admins.archive(f.orgA, f.admin, v.id());
        f.admins.restore(f.orgA, f.admin, v.id());
        assertThat(f.events.of(AuditEvent.class)).noneMatch(a -> a.action() == AuditEvent.Action.DELETED);
    }

    @Test
    void unknownCrossOrgAndUnauthorised() {
        ServiceView v = f.create("a");
        assertThatThrownBy(() -> f.admins.archive(f.orgA, f.admin, new ServiceId(UUID.randomUUID()))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.admins.archive(f.orgB, f.admin, v.id())).isInstanceOf(NotFoundException.class);
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        for (var actor : List.of(f.viewer, f.responder)) {
            assertThatThrownBy(() -> f.admins.archive(f.orgA, actor, v.id())).isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> f.admins.restore(f.orgA, actor, v.id())).isInstanceOf(ForbiddenException.class);
        }
    }
}
