package com.firebreak.incident.internal.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.common.Actor;
import com.firebreak.incident.api.AlertSource;
import com.firebreak.incident.api.AlertState;
import com.firebreak.incident.api.IngestAlert;
import com.firebreak.incident.support.IncidentFixture;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Concurrent ingest of the same alert opens exactly one triage item (unique open key plus retry). */
class IncidentRaceIT {

    @Test
    void concurrentIngestOfSameFingerprintCreatesOneItem() throws Exception {
        IncidentFixture f = new IncidentFixture();
        Actor.IntegrationActor grafana = new Actor.IntegrationActor("grafana");
        f.policy.integration(f.orgA, grafana, Capability.VIEW_INCIDENTS, Capability.DECLARE_INCIDENT);
        f.currentOrg = f.orgA;
        f.current = grafana;
        IngestAlert cmd = new IngestAlert(AlertSource.GENERIC_WEBHOOK, "same", "Latency", "d", AlertState.FIRING, null, Map.of(), "{}",
                Set.of(f.svc1), null);
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Object>> jobs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                jobs.add(() -> f.triage.ingest(cmd));
            }
            for (Future<Object> r : pool.invokeAll(jobs)) {
                r.get();
            }
        } finally {
            pool.shutdownNow();
        }
        f.asAdmin();
        var inbox = f.triage.listOpen(new PageRequest(0, 25));
        assertThat(inbox.items()).hasSize(1);
        assertThat(inbox.items().get(0).alerts()).hasSize(1);
    }
}
