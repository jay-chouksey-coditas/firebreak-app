package com.firebreak.catalog.internal.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.catalog.api.AlertMatchSpec;
import com.firebreak.catalog.api.ImportChange;
import com.firebreak.catalog.api.ImportError;
import com.firebreak.catalog.api.ImportFailedException;
import com.firebreak.catalog.api.ImportRequest;
import com.firebreak.catalog.api.ImportResult;
import com.firebreak.catalog.api.OnCallSpec;
import com.firebreak.catalog.api.RunbookSpec;
import com.firebreak.catalog.api.ServiceQuery;
import com.firebreak.catalog.api.ServiceSpec;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.events.RunbookLinksChanged;
import com.firebreak.catalog.api.events.ServiceArchived;
import com.firebreak.catalog.api.events.ServiceCatalogImported;
import com.firebreak.catalog.api.events.ServiceCreated;
import com.firebreak.catalog.api.events.ServiceDependenciesChanged;
import com.firebreak.catalog.api.events.ServiceUpdated;
import com.firebreak.catalog.internal.service.ServiceWriter;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.TeamId;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TC-CAT-IMP-001..018/020..036/040..057, AUTH-026, AUD-008, ORG-021/040/057, EVT-008, NFR-004. */
class ImportServiceIT {

    private final CatalogFixture f = new CatalogFixture();

    private static ServiceSpec spec(String key, String name, String team, String... deps) {
        return new ServiceSpec(key, name, team, null, List.of(deps), null, List.of(), List.of());
    }

    private ImportResult run(boolean dryRun, boolean prune, ServiceSpec... specs) {
        return f.imports.importServices(f.orgA, f.admin, new ImportRequest(List.of(specs), dryRun, prune));
    }

    private ServiceSpec rich(String key, String team, String... deps) {
        return new ServiceSpec(key, "Name " + key, team, "TIER_2", List.of(deps),
                new OnCallSpec("PAGERDUTY", "PX-" + key, "PY-" + key),
                List.of(new RunbookSpec("Runbook " + key, "https://wiki.example.com/" + key, List.of())),
                List.of(new AlertMatchSpec("service", key)));
    }

    @Test
    void createsServicesEdgesRunbooksRulesAndOnCall() {
        ImportResult r = run(false, false, rich("a", "payments", "b", "c"), rich("b", "platform", "c"), rich("c", "payments"));

        assertThat(r.counts()).isEqualTo(new ImportResult.Counts(3, 0, 0, 0));
        assertThat(r.errors()).isEmpty();
        ServiceView a = f.catalog.findByKey(f.orgA, "a").orElseThrow();
        ServiceView b = f.catalog.findByKey(f.orgA, "b").orElseThrow();
        ServiceView c = f.catalog.findByKey(f.orgA, "c").orElseThrow();
        assertThat(a.dependsOn()).containsExactlyInAnyOrder(b.id(), c.id());
        assertThat(b.dependsOn()).containsExactly(c.id());
        assertThat(a.owningTeamId()).isEqualTo(f.teamPay);
        assertThat(a.onCallRef().externalServiceId()).isEqualTo("PX-a");
        assertThat(a.runbooks()).hasSize(1);
        assertThat(a.alertMatchRules()).hasSize(1);
        assertThat(a.tier().name()).isEqualTo("TIER_2");

        assertThat(f.events.of(ServiceCreated.class)).hasSize(3);
        assertThat(f.events.of(AuditEvent.class).stream().filter(e -> e.action() == AuditEvent.Action.CREATED)).hasSize(3);
        assertThat(f.events.of(ServiceDependenciesChanged.class)).hasSize(2);
        assertThat(f.events.of(RunbookLinksChanged.class)).hasSize(3);
        List<Object> all = f.events.all();
        assertThat(all.get(all.size() - 1)).isInstanceOf(ServiceCatalogImported.class);
        ServiceCatalogImported imported = (ServiceCatalogImported) all.get(all.size() - 1);
        assertThat(imported.importId()).isEqualTo(r.importId());
        assertThat(imported.created()).isEqualTo(3);
        assertThat(f.events.of(ServiceCatalogImported.class)).hasSize(1);
    }

    @Test
    void yamlAndJsonFilesGiveTheSameResult() {
        ImportDocumentParser parser = new ImportDocumentParser();
        String yaml = "apiVersion: firebreak/v1\nkind: ServiceCatalog\nservices:\n  - key: a\n    name: A\n    owningTeam: payments\n"
                + "    dependsOn: [b]\n  - key: b\n    name: B\n    owningTeam: payments\n";
        String json = "{\"apiVersion\":\"firebreak/v1\",\"kind\":\"ServiceCatalog\",\"services\":[{\"key\":\"a\",\"name\":\"A\","
                + "\"owningTeam\":\"payments\",\"dependsOn\":[\"b\"]},{\"key\":\"b\",\"name\":\"B\",\"owningTeam\":\"payments\"}]}";
        ImportResult y = f.imports.importServices(f.orgA, f.admin,
                new ImportRequest(parser.parse(yaml.getBytes(StandardCharsets.UTF_8), "application/yaml"), true, false));
        ImportResult j = f.imports.importServices(f.orgA, f.admin,
                new ImportRequest(parser.parse(json.getBytes(StandardCharsets.UTF_8), "application/json"), true, false));
        assertThat(y.changes()).isEqualTo(j.changes());
        assertThat(y.counts()).isEqualTo(j.counts());
    }

    @Test
    void dryRunWritesAndPublishesNothing() {
        ImportResult r = run(true, false, spec("a", "A", "payments"), spec("b", "B", "payments", "a"));
        assertThat(r.dryRun()).isTrue();
        assertThat(r.changes()).extracting(ImportChange::kind).containsOnly(ImportChange.Kind.CREATE);
        assertThat(f.catalog.search(f.orgA, ServiceQuery.firstPage()).total()).isZero();
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void reimportIsAllUnchangedAndPublishesNothing() {
        ServiceSpec[] file = {rich("a", "payments", "b"), rich("b", "platform")};
        run(false, false, file);
        long versionA = f.catalog.findByKey(f.orgA, "a").orElseThrow().version();
        f.events.clear();

        List<ServiceSpec> shuffled = new ArrayList<>(List.of(file));
        Collections.reverse(shuffled);
        for (boolean prune : new boolean[] {false, true}) {
            ImportResult r = f.imports.importServices(f.orgA, f.admin, new ImportRequest(shuffled, false, prune));
            assertThat(r.counts()).isEqualTo(new ImportResult.Counts(0, 0, 0, 2));
            assertThat(r.changes()).extracting(ImportChange::kind).containsOnly(ImportChange.Kind.UNCHANGED);
        }
        assertThat(f.events.all()).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().version()).isEqualTo(versionA);
    }

    @Test
    void updatesReportChangedFieldsAndOmittedOptionalsAreCleared() {
        run(false, false, rich("a", "payments", "b"), rich("b", "payments"));
        f.events.clear();
        ServiceSpec bare = spec("a", "Name a", "payments");
        ImportResult r = run(false, false, bare, rich("b", "payments"));
        ImportChange change = r.changes().get(0);
        assertThat(change.kind()).isEqualTo(ImportChange.Kind.UPDATE);
        assertThat(change.changedFields()).containsExactlyInAnyOrder("tier", "onCallRef", "alertMatchRules", "dependsOn", "runbooks");
        ServiceView a = f.catalog.findByKey(f.orgA, "a").orElseThrow();
        assertThat(a.tier()).isNull();
        assertThat(a.onCallRef()).isNull();
        assertThat(a.dependsOn()).isEmpty();
        assertThat(a.runbooks()).isEmpty();
        assertThat(a.alertMatchRules()).isEmpty();
        assertThat(f.events.of(ServiceUpdated.class)).hasSize(1);
    }

    @Test
    void reversedRunbookOrderIsAnUpdate() {
        ServiceSpec two = new ServiceSpec("a", "A", "payments", null, List.of(), null,
                List.of(new RunbookSpec("One", "https://wiki/1", List.of()), new RunbookSpec("Two", "https://wiki/2", List.of())),
                List.of());
        run(false, false, two);
        ServiceSpec reversed = new ServiceSpec("a", "A", "payments", null, List.of(), null,
                List.of(new RunbookSpec("Two", "https://wiki/2", List.of()), new RunbookSpec("One", "https://wiki/1", List.of())),
                List.of());
        ImportResult r = run(false, false, reversed);
        assertThat(r.changes().get(0).changedFields()).containsExactly("runbooks");
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().runbooks()).extracting(l -> l.title()).containsExactly("Two", "One");
    }

    @Test
    void owningTeamByNameOrByIdAndForwardReferencesAndCycles() {
        ImportResult r = run(false, false, spec("a", "A", f.teamPlat.value().toString(), "b"), spec("b", "B", "PAYMENTS", "a"));
        assertThat(r.errors()).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().owningTeamId()).isEqualTo(f.teamPlat);
        assertThat(f.catalog.findByKey(f.orgA, "b").orElseThrow().owningTeamId()).isEqualTo(f.teamPay);
        assertThat(f.catalog.findByKey(f.orgA, "b").orElseThrow().dependsOn()).hasSize(1);
    }

    @Test
    void dependsOnExistingServiceNotInFile() {
        f.create("existing");
        ImportResult r = run(false, false, spec("a", "A", "payments", "existing"));
        assertThat(r.errors()).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().dependsOn()).hasSize(1);
    }

    @Test
    void pruneArchivesMissingAndNoPruneLeavesThem() {
        f.create("keep");
        f.create("gone");
        run(false, false, spec("keep", "Service keep", "payments"));
        assertThat(f.catalog.isActive(f.orgA, f.catalog.findByKey(f.orgA, "gone").orElseThrow().id())).isTrue();
        f.events.clear();
        ImportResult r = run(false, true, spec("keep", "Service keep", "payments"));
        assertThat(r.counts()).isEqualTo(new ImportResult.Counts(0, 0, 1, 1));
        assertThat(f.catalog.findByKey(f.orgA, "gone").orElseThrow().status()).isEqualTo(ServiceStatus.ARCHIVED);
        assertThat(f.events.of(ServiceArchived.class)).hasSize(1);
    }

    @Test
    void emptyFileWithPruneDryRunListsEveryArchive() {
        f.create("a");
        f.create("b");
        ImportResult r = run(true, true);
        assertThat(r.changes()).extracting(ImportChange::kind).containsOnly(ImportChange.Kind.ARCHIVE).hasSize(2);
        assertThat(f.catalog.search(f.orgA, ServiceQuery.firstPage()).total()).isEqualTo(2);
    }

    @Test
    void mixedKindsAreCounted() {
        f.create("upd");
        f.create("same");
        f.create("gone");
        ImportResult r = run(false, true, spec("new", "New", "payments"),
                new ServiceSpec("upd", "Renamed", "payments", null, List.of(), null, List.of(), List.of()),
                spec("same", "Service same", "payments"));
        assertThat(r.counts()).isEqualTo(new ImportResult.Counts(1, 1, 1, 1));
        assertThat(f.events.of(ServiceCatalogImported.class).get(0).unchanged()).isEqualTo(1);
    }

    @Test
    void everyErrorIsReportedWithIndexAndNothingIsApplied() {
        f.create("existing");
        long before = f.catalog.search(f.orgA, ServiceQuery.firstPage()).total();
        f.events.clear();
        ImportResult dry = run(true, false,
                spec("ok-1", "Fine", "payments"),
                spec("bad-team", "B", "nope"),
                spec("ok-2", "Fine 2", "payments", "ghost"),
                spec("Bad Key", "C", "payments"),
                spec("no-name", "", "payments"));
        assertThat(dry.errors()).extracting(ImportError::index).contains(1, 2, 3, 4);
        assertThat(dry.errors()).extracting(ImportError::field).contains("owningTeam", "dependsOn", "key", "name");
        assertThat(dry.errors().stream().filter(e -> e.index() == 2).findFirst().orElseThrow().key()).isEqualTo("ok-2");

        assertThatThrownBy(() -> run(false, false, spec("ok-1", "Fine", "payments"), spec("bad-team", "B", "nope")))
                .isInstanceOfSatisfying(ImportFailedException.class, e -> assertThat(e.result().errors()).hasSize(1));
        assertThat(f.catalog.search(f.orgA, ServiceQuery.firstPage()).total()).isEqualTo(before);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void nameClashesAndDuplicatesAreErrors() {
        f.create(f.orgA, "existing", "Taken Name", f.teamPay);
        ImportResult r = run(true, false, spec("a", "Taken name", "payments"), spec("b", "Other", "payments"),
                spec("b", "Another", "payments"), spec("c", "other", "payments"));
        assertThat(r.errors()).extracting(ImportError::index).contains(0, 2, 3);
    }

    @Test
    void renameOfExistingToPrunedServicesNameWorksAndSwapsWork() {
        f.create(f.orgA, "a", "Alpha", f.teamPay);
        f.create(f.orgA, "b", "Beta", f.teamPay);
        ImportResult swap = run(false, false, spec("a", "Beta", "payments"), spec("b", "Alpha", "payments"));
        assertThat(swap.errors()).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().name()).isEqualTo("Beta");
        assertThat(f.catalog.findByKey(f.orgA, "b").orElseThrow().name()).isEqualTo("Alpha");

        f.create(f.orgA, "c", "Gamma", f.teamPay);
        ImportResult rename = run(false, true, spec("a", "Gamma", "payments"), spec("b", "Alpha", "payments"));
        assertThat(rename.errors()).isEmpty();
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().name()).isEqualTo("Gamma");
        assertThat(f.catalog.findByKey(f.orgA, "c").orElseThrow().status()).isEqualTo(ServiceStatus.ARCHIVED);
    }

    @Test
    void archivedKeyAndArchivedOrPrunedDependencyAreErrors() {
        ServiceView old = f.create("old");
        f.admins.archive(f.orgA, f.admin, old.id());
        f.create("victim");
        ImportResult r = run(true, false, spec("old", "Old", "payments"));
        assertThat(r.errors()).extracting(ImportError::field).contains("key");
        ImportResult dep = run(true, false, spec("a", "A", "payments", "old"));
        assertThat(dep.errors()).extracting(ImportError::field).contains("dependsOn");
        ImportResult pruned = run(true, true, spec("a", "A", "payments", "victim"));
        assertThat(pruned.errors()).hasSize(1);
        assertThat(pruned.errors().get(0).message()).contains("pruned");
    }

    @Test
    void archivedTeamAndOtherOrgTeamAreErrors() {
        TeamId old = f.directory.addTeam(f.orgA, "old-team");
        f.directory.archiveTeam(f.orgA, old);
        TeamId foreign = f.directory.addTeam(f.orgB, "foreign-team");
        for (String team : List.of("old-team", old.value().toString(), "foreign-team", foreign.value().toString())) {
            ImportResult r = run(true, false, spec("a", "A", team));
            assertThat(r.errors()).as(team).extracting(ImportError::field).contains("owningTeam");
        }
    }

    @Test
    void duplicateDependsOnEntriesBecomeOneEdge() {
        run(false, false, spec("b", "B", "payments"), spec("a", "A", "payments", "b", "b"));
        assertThat(f.catalog.findByKey(f.orgA, "a").orElseThrow().dependsOn()).hasSize(1);
    }

    @Test
    void faultMidImportRollsBackAndPublishesNothing() {
        ServiceSpec[] file = new ServiceSpec[20];
        for (int i = 0; i < file.length; i++) {
            file[i] = spec("s" + i, "Svc " + i, "payments");
        }
        // sabotage: a service with the 15th key appears through a side door after planning would see it as free
        ServiceWriter exploding = new ServiceWriter(f.repo, f.views, f.directory, f.clock, f.json) {
            private int calls;

            @Override
            public ServiceView create(com.firebreak.common.OrgId org, com.firebreak.common.Actor actor,
                    com.firebreak.catalog.api.ServiceDraft draft, Set<com.firebreak.common.ServiceId> dependsOn,
                    List<com.firebreak.catalog.api.RunbookLinkDraft> runbooks, com.firebreak.catalog.internal.service.Outbox out) {
                if (++calls == 15) {
                    throw new IllegalStateException("fault");
                }
                return super.create(org, actor, draft, dependsOn, runbooks, out);
            }
        };
        ImportService svc = new ImportService(f.repo, f.views, exploding, f.authz, f.directory, f.tx, f.events, f.clock);
        assertThatThrownBy(() -> svc.importServices(f.orgA, f.admin, new ImportRequest(List.of(file), false, false)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(f.catalog.search(f.orgA, ServiceQuery.firstPage()).total()).isZero();
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void sameFileIntoTwoOrgsIsIndependent() {
        f.directory.addTeam(f.orgB, "payments");
        f.imports.importServices(f.orgA, f.admin, new ImportRequest(List.of(spec("a", "A", "payments")), false, false));
        ImportResult b = f.imports.importServices(f.orgB, f.admin, new ImportRequest(List.of(spec("a", "A", "payments")), false, false));
        assertThat(b.counts().created()).isEqualTo(1);
        assertThat(f.catalog.search(f.orgB, ServiceQuery.firstPage()).total()).isEqualTo(1);
    }

    @Test
    void onlyAdminsMayImportEvenAsDryRun() {
        f.directory.addMember(f.orgA, f.teamPay, f.responderUser);
        for (var actor : List.of(f.viewer, f.responder)) {
            assertThatThrownBy(() -> f.imports.importServices(f.orgA, actor, new ImportRequest(List.of(), true, false)))
                    .isInstanceOf(ForbiddenException.class);
        }
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void importedServiceRespectsNameUniquenessAgainstRealWritesAfterwards() {
        run(false, false, spec("a", "Alpha", "payments"));
        assertThatThrownBy(() -> f.create(f.orgA, "z", "alpha", f.teamPay)).isInstanceOf(com.firebreak.common.ConflictException.class);
    }

    @Test
    void thousandServicesAndTenThousandEdgesImportQuickly() {
        int n = 1000;
        List<ServiceSpec> specs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<String> deps = new ArrayList<>();
            for (int d = 1; d <= 10; d++) {
                deps.add("svc-" + ((i + d * 37) % n));
            }
            specs.add(new ServiceSpec("svc-" + i, "Service " + i, "payments", null, deps, null,
                    List.of(), List.of(new AlertMatchSpec("service", "svc-" + i))));
        }
        long start = System.nanoTime();
        ImportResult r = f.imports.importServices(f.orgA, f.admin, new ImportRequest(specs, false, false));
        Duration took = Duration.ofNanos(System.nanoTime() - start);
        assertThat(r.counts().created()).isEqualTo(n);
        assertThat(took).isLessThan(Duration.ofSeconds(30));
        long edges = f.jdbc.sql("select count(*) from catalog_dependency").query(Long.class).single();
        assertThat(edges).isEqualTo(10_000);
        assertThat(UUID.randomUUID()).isNotNull();
    }
}
