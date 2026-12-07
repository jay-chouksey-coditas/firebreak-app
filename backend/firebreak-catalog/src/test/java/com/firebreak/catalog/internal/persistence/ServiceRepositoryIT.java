package com.firebreak.catalog.internal.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/** TC-CAT-SVC-042..045, ORG-043, DEP-005: constraints, tenant scoping and optimistic locking at the SQL level. */
class ServiceRepositoryIT {

    private final CatalogFixture f = new CatalogFixture();
    private final ServiceRepository repo = f.repo;

    private ServiceRow row(OrgId org, String key, String name, ServiceStatus status) {
        return new ServiceRow(new ServiceId(UUID.randomUUID()), org, key, name, new TeamId(UUID.randomUUID()), null, null,
                status, false, 0, CatalogFixture.T0, CatalogFixture.T0);
    }

    @Test
    void sameKeyAndNameInTwoOrgsIsFine() {
        repo.insert(row(f.orgA, "checkout-api", "Checkout API", ServiceStatus.ACTIVE));
        repo.insert(row(f.orgB, "checkout-api", "Checkout API", ServiceStatus.ACTIVE));
        assertThat(repo.findByKey(f.orgA, "checkout-api")).isPresent();
        assertThat(repo.findByKey(f.orgB, "checkout-api")).isPresent();
    }

    @Test
    void duplicateKeyInOneOrgIsRejected() {
        repo.insert(row(f.orgA, "checkout-api", "Checkout API", ServiceStatus.ACTIVE));
        assertThatThrownBy(() -> repo.insert(row(f.orgA, "checkout-api", "Other", ServiceStatus.ACTIVE)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void activeNameIsUniqueCaseInsensitivelyButReusableAfterArchive() {
        ServiceRow first = row(f.orgA, "a", "Checkout API", ServiceStatus.ACTIVE);
        repo.insert(first);
        assertThatThrownBy(() -> repo.insert(row(f.orgA, "b", "checkout api", ServiceStatus.ACTIVE)))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(repo.update(new ServiceRow(first.id(), f.orgA, "a", first.name(), first.owningTeamId(), null, null,
                ServiceStatus.ARCHIVED, false, 1, CatalogFixture.T0, CatalogFixture.T0), 0)).isTrue();
        repo.insert(row(f.orgA, "b", "checkout api", ServiceStatus.ACTIVE));
        assertThat(repo.activeNameTaken(f.orgA, "checkout api", null)).isTrue();
    }

    @Test
    void otherOrgIdIsNotFound() {
        ServiceRow a = row(f.orgA, "a", "A", ServiceStatus.ACTIVE);
        repo.insert(a);
        assertThat(repo.find(f.orgB, a.id())).isEmpty();
        assertThat(repo.findAll(f.orgB, java.util.List.of(a.id()))).isEmpty();
        assertThat(repo.findAll(f.orgA, java.util.List.of(a.id()))).hasSize(1);
    }

    @Test
    void staleVersionWritesNothing() {
        ServiceRow a = row(f.orgA, "a", "A", ServiceStatus.ACTIVE);
        repo.insert(a);
        ServiceRow next = new ServiceRow(a.id(), f.orgA, "a", "A2", a.owningTeamId(), null, null, ServiceStatus.ACTIVE, false,
                1, CatalogFixture.T0, CatalogFixture.T0);
        assertThat(repo.update(next, 0)).isTrue();
        assertThat(repo.update(next, 0)).isFalse();
        assertThat(repo.find(f.orgA, a.id()).orElseThrow().name()).isEqualTo("A2");
    }

    @Test
    void racingWritersOnSameVersionHaveOneWinner() throws Exception {
        ServiceRow a = row(f.orgA, "a", "A", ServiceStatus.ACTIVE);
        repo.insert(a);
        AtomicInteger wins = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        Thread[] threads = new Thread[4];
        for (int i = 0; i < threads.length; i++) {
            String name = "A" + i;
            threads[i] = new Thread(() -> {
                try {
                    go.await();
                    ServiceRow next = new ServiceRow(a.id(), f.orgA, "a", name, a.owningTeamId(), null, null,
                            ServiceStatus.ACTIVE, false, 1, CatalogFixture.T0, CatalogFixture.T0);
                    if (repo.update(next, 0)) {
                        wins.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            threads[i].start();
        }
        go.countDown();
        for (Thread t : threads) {
            t.join();
        }
        assertThat(wins.get()).isEqualTo(1);
    }

    @Test
    void duplicateEdgeIsRejected() {
        ServiceRow a = row(f.orgA, "a", "A", ServiceStatus.ACTIVE);
        ServiceRow b = row(f.orgA, "b", "B", ServiceStatus.ACTIVE);
        repo.insert(a);
        repo.insert(b);
        repo.replaceDependencies(f.orgA, a.id(), java.util.List.of(b.id()));
        assertThat(repo.children(f.orgA, java.util.List.of(a.id())).dependencies().get(a.id())).containsExactly(b.id());
        assertThatThrownBy(() -> f.jdbc.sql("insert into catalog_dependency (org_id, service_id, depends_on_id) values (?,?,?)")
                .params(f.orgA.value(), a.id().value(), b.id().value()).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
