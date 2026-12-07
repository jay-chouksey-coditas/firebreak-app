package com.firebreak.catalog.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.AlertMatchRule;
import com.firebreak.catalog.api.ServiceAlertMatchRules;
import com.firebreak.catalog.api.ServicePage;
import com.firebreak.catalog.api.ServiceQuery;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceSummary;
import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import com.firebreak.common.ValidationException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-READ-001..013/040..048, ORG-001/041/042, AMR-001/002/004/042/043, LIFE-006, SPC-005, ARCH-006. */
class ServiceCatalogServiceIT {

    private final CatalogFixture f = new CatalogFixture();

    private ServiceQuery q(String text) {
        return new ServiceQuery(text, null, null, null, 0, 50);
    }

    @Test
    void defaultSearchReturnsActiveOnly() {
        ServiceView a = f.create("a");
        ServiceView b = f.create("b");
        f.admins.archive(f.orgA, f.admin, b.id());
        ServicePage page = f.catalog.search(f.orgA, ServiceQuery.firstPage());
        assertThat(page.items()).extracting(ServiceSummary::id).containsExactly(a.id());
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(50);
    }

    @Test
    void textMatchesNameOrKeyCaseInsensitively() {
        f.create(f.orgA, "checkout-api", "Payments Gateway", f.teamPay);
        f.create(f.orgA, "billing", "CHECKOUT Web", f.teamPay);
        f.create(f.orgA, "other", "Other", f.teamPay);
        assertThat(f.catalog.search(f.orgA, q("checkout")).items()).hasSize(2);
        assertThat(f.catalog.search(f.orgA, q("  CHECKOUT-api ")).items()).hasSize(1);
    }

    @Test
    void textIsLiteral() {
        f.create(f.orgA, "a", "100% Reliable", f.teamPay);
        f.create(f.orgA, "b", "snake_case", f.teamPay);
        f.create(f.orgA, "c", "Plain", f.teamPay);
        for (String hostile : List.of("%", "_", "\\", "'; drop table catalog_service--")) {
            ServicePage page = f.catalog.search(f.orgA, q(hostile));
            assertThat(page.items().size()).isLessThanOrEqualTo(1);
        }
        assertThat(f.catalog.search(f.orgA, q("%")).items()).extracting(ServiceSummary::key).containsExactly("a");
        assertThat(f.catalog.search(f.orgA, q("_")).items()).extracting(ServiceSummary::key).containsExactly("b");
        assertThat(f.catalog.search(f.orgA, q("'; drop table catalog_service--")).items()).isEmpty();
        assertThat(f.catalog.search(f.orgA, ServiceQuery.firstPage()).total()).isEqualTo(3);
    }

    @Test
    void filtersByTeamTierStatusAndIntersection() {
        ServiceView a = f.admins.create(f.orgA, f.admin, new ServiceDraft("a", "A", f.teamPay, Tier.TIER_1, null, List.of()));
        f.admins.create(f.orgA, f.admin, new ServiceDraft("b", "B", f.teamPay, Tier.TIER_2, null, List.of()));
        ServiceView c = f.admins.create(f.orgA, f.admin, new ServiceDraft("c", "C", f.teamPlat, Tier.TIER_1, null, List.of()));
        f.admins.archive(f.orgA, f.admin, c.id());
        assertThat(f.catalog.search(f.orgA, new ServiceQuery(null, f.teamPay, null, null, 0, 50)).items()).hasSize(2);
        assertThat(f.catalog.search(f.orgA, new ServiceQuery(null, null, Tier.TIER_1, null, 0, 50)).items())
                .extracting(ServiceSummary::id).containsExactly(a.id());
        assertThat(f.catalog.search(f.orgA, new ServiceQuery(null, null, null, ServiceStatus.ARCHIVED, 0, 50)).items())
                .extracting(ServiceSummary::id).containsExactly(c.id());
        assertThat(f.catalog.search(f.orgA, new ServiceQuery(null, f.teamPay, Tier.TIER_1, ServiceStatus.ACTIVE, 0, 50)).items())
                .extracting(ServiceSummary::id).containsExactly(a.id());
    }

    @Test
    void findByKeyIsExactAndFindAllKeepsArchivedAndDropsForeignIds() {
        ServiceView a = f.create("checkout-api");
        ServiceView b = f.create("b");
        f.admins.archive(f.orgA, f.admin, b.id());
        TeamId teamB = f.directory.addTeam(f.orgB, "t");
        ServiceView foreign = f.create(f.orgB, "x", "X", teamB);
        assertThat(f.catalog.findByKey(f.orgA, "Checkout-API")).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "checkout-api")).isPresent();
        assertThat(f.catalog.findAll(f.orgA, List.of(a.id(), b.id(), foreign.id(), new ServiceId(UUID.randomUUID()))))
                .extracting(ServiceView::id).containsExactlyInAnyOrder(a.id(), b.id());
        assertThat(f.catalog.findAll(f.orgA, List.of())).isEmpty();
        assertThat(f.catalog.isActive(f.orgA, a.id())).isTrue();
        assertThat(f.catalog.isActive(f.orgA, b.id())).isFalse();
        assertThat(f.catalog.isActive(f.orgA, foreign.id())).isFalse();
        assertThat(f.catalog.find(f.orgA, foreign.id())).isEmpty();
        assertThat(f.catalog.runbooks(f.orgA, foreign.id())).isEmpty();
    }

    @Test
    void badPagingIsRejected() {
        for (int[] pageSize : new int[][] {{0, 201}, {0, 0}, {0, -1}, {-1, 50}}) {
            assertThatThrownBy(() -> f.catalog.search(f.orgA, ServiceQuery.firstPage().withPage(pageSize[0], pageSize[1])))
                    .isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void pagesAreStableAndCoverEverything() {
        for (int i = 0; i < 120; i++) {
            f.create(f.orgA, "s" + i, "Svc " + String.format("%03d", i), f.teamPay);
        }
        List<ServiceId> all = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            ServicePage page = f.catalog.search(f.orgA, ServiceQuery.firstPage().withPage(p, 50));
            assertThat(page.total()).isEqualTo(120);
            page.items().forEach(s -> all.add(s.id()));
        }
        assertThat(new HashSet<>(all)).hasSize(120);
        List<ServiceId> again = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            f.catalog.search(f.orgA, ServiceQuery.firstPage().withPage(p, 50)).items().forEach(s -> again.add(s.id()));
        }
        assertThat(again).isEqualTo(all);
        assertThat(f.catalog.search(f.orgA, ServiceQuery.firstPage().withPage(0, 200)).items()).hasSize(120);
    }

    @Test
    void alertMatchRulesFeedCoversActiveServicesOfOneOrg() {
        TeamId teamB = f.directory.addTeam(f.orgB, "t");
        ServiceView a = f.admins.create(f.orgA, f.admin, new ServiceDraft("a", "A", f.teamPay, null, null,
                List.of(new AlertMatchRule("service", "checkout-api"))));
        ServiceView archived = f.admins.create(f.orgA, f.admin, new ServiceDraft("b", "B", f.teamPay, null, null,
                List.of(new AlertMatchRule("service", "b"))));
        f.admins.create(f.orgA, f.admin, f.draft("none"));
        f.admins.create(f.orgB, f.admin, new ServiceDraft("a", "A", teamB, null, null,
                List.of(new AlertMatchRule("service", "checkout-api"))));
        f.admins.archive(f.orgA, f.admin, archived.id());

        List<ServiceAlertMatchRules> rules = f.catalog.alertMatchRules(f.orgA);
        assertThat(rules).hasSize(1);
        assertThat(rules.get(0).serviceId()).isEqualTo(a.id());
        assertThat(rules.get(0).rules()).containsExactly(new AlertMatchRule("service", "checkout-api"));

        f.admins.restore(f.orgA, f.admin, archived.id());
        assertThat(f.catalog.alertMatchRules(f.orgA)).hasSize(2);
        assertThat(f.catalog.alertMatchRules(f.orgB)).hasSize(1);
    }

    @Test
    void everyMethodIsOrgScoped() {
        TeamId teamB = f.directory.addTeam(f.orgB, "t");
        ServiceView a = f.create("shared");
        ServiceView b = f.create(f.orgB, "shared", "Service shared", teamB);
        assertThat(f.catalog.findByKey(f.orgB, "shared").orElseThrow().id()).isEqualTo(b.id());
        assertThat(f.catalog.search(f.orgB, ServiceQuery.firstPage()).items()).extracting(ServiceSummary::id).containsExactly(b.id());
        assertThat(f.catalog.findByOwningTeam(f.orgB, f.teamPay)).isEmpty();
        assertThat(f.catalog.findByOwningTeam(f.orgA, f.teamPay)).extracting(ServiceSummary::id).containsExactly(a.id());
        Set<ServiceId> ids = Set.of(a.id());
        assertThat(f.catalog.findAll(f.orgB, ids)).isEmpty();
    }
}
