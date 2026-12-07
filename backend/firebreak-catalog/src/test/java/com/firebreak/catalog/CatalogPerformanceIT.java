package com.firebreak.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.catalog.api.AlertMatchSpec;
import com.firebreak.catalog.api.ImportRequest;
import com.firebreak.catalog.api.ServiceContact;
import com.firebreak.catalog.api.ServiceQuery;
import com.firebreak.catalog.api.ServiceSpec;
import com.firebreak.catalog.api.ServiceSummary;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.ServiceId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * TC-CAT-NFR-001/003/005/009/011 and READ-040 on 1,000 services and 10,000 edges (H2, in process, so the numbers are
 * a floor check of the code paths, not a production benchmark). Excluded from the normal build:
 * {@code mvnw -pl firebreak-catalog test -DexcludedGroups=none -Dgroups=perf}.
 */
@Tag("perf")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CatalogPerformanceIT {

    private static final int N = 1000;
    private final CatalogFixture f = new CatalogFixture();
    private List<ServiceSummary> all;

    @BeforeAll
    void load() {
        List<ServiceSpec> specs = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            List<String> deps = new ArrayList<>();
            for (int d = 1; d <= 10; d++) {
                deps.add("svc-" + ((i + d * 37) % N));
            }
            List<AlertMatchSpec> rules = new ArrayList<>();
            for (int r = 0; r < 20; r++) {
                rules.add(new AlertMatchSpec("label" + r, "svc-" + i));
            }
            specs.add(new ServiceSpec("svc-" + i, "Service " + i, i % 2 == 0 ? "payments" : "platform", "TIER_" + (1 + i % 4),
                    deps, null, List.of(), rules));
        }
        f.imports.importServices(f.orgA, f.admin, new ImportRequest(specs, false, false));
        all = f.catalog.search(f.orgA, new ServiceQuery(null, null, null, null, 0, 200)).items();
    }

    private static long p95Millis(long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return sorted[(int) (sorted.length * 0.95)] / 1_000_000;
    }

    @Test
    void paginationCoversEveryServiceOnce() {
        Set<ServiceId> seen = new HashSet<>();
        for (int page = 0; page < 5; page++) {
            f.catalog.search(f.orgA, new ServiceQuery(null, null, null, null, page, 200)).items().forEach(s -> seen.add(s.id()));
        }
        assertThat(seen).hasSize(N);
    }

    @Test
    void filteredSearchP95Under300ms() {
        long[] t = new long[500];
        for (int i = 0; i < t.length; i++) {
            long s = System.nanoTime();
            f.catalog.search(f.orgA, new ServiceQuery("svc-" + (i % 100), f.teamPay, null, null, 0, 50));
            t[i] = System.nanoTime() - s;
        }
        assertThat(p95Millis(t)).isLessThan(300);
    }

    @Test
    void contactsForP95Under100ms() {
        Random rnd = new Random(7);
        long[] t = new long[500];
        List<ServiceContact> last = List.of();
        for (int i = 0; i < t.length; i++) {
            Set<ServiceId> affected = new HashSet<>();
            for (int k = 0; k <= i % 5; k++) {
                affected.add(all.get(rnd.nextInt(all.size())).id());
            }
            long s = System.nanoTime();
            last = f.suggestions.contactsFor(f.orgA, affected, 1);
            t[i] = System.nanoTime() - s;
        }
        assertThat(last).isNotEmpty();
        assertThat(p95Millis(t)).isLessThan(100);
    }

    @Test
    void incidentPageReadsP95Under50ms() {
        Random rnd = new Random(11);
        long[] t = new long[300];
        for (int i = 0; i < t.length; i++) {
            Set<ServiceId> ids = new HashSet<>();
            while (ids.size() < 20) {
                ids.add(all.get(rnd.nextInt(all.size())).id());
            }
            long s = System.nanoTime();
            var found = f.catalog.findAll(f.orgA, ids);
            f.catalog.runbooks(f.orgA, found.get(0).id());
            t[i] = System.nanoTime() - s;
        }
        assertThat(p95Millis(t)).isLessThan(50);
    }

    @Test
    void alertRulesFeedOf20000RulesP95Under300ms() {
        long[] t = new long[30];
        int rules = 0;
        for (int i = 0; i < t.length; i++) {
            long s = System.nanoTime();
            rules = f.catalog.alertMatchRules(f.orgA).stream().mapToInt(r -> r.rules().size()).sum();
            t[i] = System.nanoTime() - s;
        }
        assertThat(rules).isEqualTo(N * 20);
        assertThat(p95Millis(t)).isLessThan(300);
    }
}
