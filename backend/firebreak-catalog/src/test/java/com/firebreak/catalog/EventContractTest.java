package com.firebreak.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.catalog.api.ServiceDraft;
import com.firebreak.catalog.api.events.ServiceArchived;
import com.firebreak.catalog.api.events.ServiceCreated;
import com.firebreak.catalog.api.events.ServiceUpdated;
import com.firebreak.catalog.support.CatalogFixture;
import com.firebreak.common.DomainEvent;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * TC-CAT-EVT-010..013, ORG-003. Each published event keeps the shape recorded under {@code event-snapshots/}; consumers
 * compile against these. A deliberate change is recorded by running with {@code -Dcatalog.updateSnapshots=true}.
 */
class EventContractTest {

    private static String shape(Class<?> type) {
        return java.util.Arrays.stream(type.getRecordComponents())
                .map((RecordComponent c) -> c.getName() + ": " + c.getGenericType().getTypeName())
                .collect(Collectors.joining("\n", type.getSimpleName() + "\n", "\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ServiceCreated", "ServiceUpdated", "ServiceArchived", "ServiceRestored", "ServiceDependenciesChanged",
            "RunbookLinksChanged", "ServiceCatalogImported"})
    void eventShapeMatchesTheCommittedSnapshot(String name) throws Exception {
        Class<?> type = Class.forName("com.firebreak.catalog.api.events." + name);
        assertThat(DomainEvent.class).isAssignableFrom(type);
        String actual = shape(type);
        if (Boolean.getBoolean("catalog.updateSnapshots")) {
            Path dir = Path.of("src/test/resources/event-snapshots");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".txt"), actual, StandardCharsets.UTF_8);
        }
        try (InputStream in = EventContractTest.class.getResourceAsStream("/event-snapshots/" + name + ".txt")) {
            assertThat(in).as("snapshot for " + name + " (run once with -Dcatalog.updateSnapshots=true)").isNotNull();
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(actual);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void everyEventCarriesTheWritersOrgAndAnEventId() {
        CatalogFixture f = new CatalogFixture();
        var teamB = f.directory.addTeam(f.orgB, "billing");
        f.create("a");
        f.admins.create(f.orgB, f.admin, f.draft("b", "B", teamB));
        List<Object> all = f.events.all();
        assertThat(all).isNotEmpty();
        for (Object e : all) {
            if (e instanceof DomainEvent d) {
                assertThat(d.eventId()).isNotNull();
                assertThat(d.occurredAt()).isNotNull();
            }
        }
        assertThat(f.events.of(ServiceCreated.class)).extracting(ServiceCreated::orgId).containsExactlyInAnyOrder(f.orgA, f.orgB);
        assertThat(f.events.of(ServiceCreated.class)).extracting(ServiceCreated::eventId).doesNotHaveDuplicates();
    }

    @Test
    void archiveAlwaysEmitsAndOwnerChangeIsVisibleInChangedFields() {
        CatalogFixture f = new CatalogFixture();
        var v = f.create("a");
        f.events.clear();
        f.admins.update(f.orgA, f.admin, v.id(), new ServiceDraft("a", v.name(), f.teamPlat, null, null, List.of()), v.version());
        assertThat(f.events.of(ServiceUpdated.class)).hasSize(1);
        ServiceUpdated u = f.events.of(ServiceUpdated.class).get(0);
        assertThat(u.owningTeamId()).isEqualTo(f.teamPlat);
        assertThat(u.changedFields()).contains("owningTeamId");
        f.events.clear();
        f.admins.archive(f.orgA, f.admin, v.id());
        assertThat(f.events.of(ServiceArchived.class)).hasSize(1);
    }
}
