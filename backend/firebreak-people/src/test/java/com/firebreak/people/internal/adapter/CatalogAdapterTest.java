package com.firebreak.people.internal.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.firebreak.catalog.api.OnCallReference;
import com.firebreak.catalog.api.OnCallTool;
import com.firebreak.catalog.api.Relation;
import com.firebreak.catalog.api.ResponderSuggestions;
import com.firebreak.catalog.api.ServiceCatalog;
import com.firebreak.catalog.api.ServiceContact;
import com.firebreak.catalog.api.ServiceStatus;
import com.firebreak.catalog.api.ServiceView;
import com.firebreak.catalog.api.Tier;
import com.firebreak.common.OrgId;
import com.firebreak.common.ServiceId;
import com.firebreak.common.TeamId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** PPL-T14: CatalogPort over catalog.api (owner and on-call reference, related services). */
class CatalogAdapterTest {

    final ServiceCatalog catalog = mock(ServiceCatalog.class);
    final ResponderSuggestions suggestions = mock(ResponderSuggestions.class);
    final CatalogAdapter adapter = new CatalogAdapter(catalog, suggestions);
    final OrgId org = new OrgId(UUID.randomUUID());

    private ServiceView view(ServiceId id, TeamId team, OnCallReference ref) {
        return new ServiceView(id, org, "pay", "Payments", team, Tier.TIER_1, ref, ServiceStatus.ACTIVE, team == null, 0, Instant.EPOCH, Instant.EPOCH,
                Set.of(), List.of(), List.of(), List.of());
    }

    @Test
    void serviceMapsOwnerAndOnCallReference() {
        ServiceId id = new ServiceId(UUID.randomUUID());
        TeamId team = new TeamId(UUID.randomUUID());
        when(catalog.find(org, id)).thenReturn(Optional.of(view(id, team, new OnCallReference(OnCallTool.PAGERDUTY, "PX1", "ESC1"))));
        var ref = adapter.service(org, id).orElseThrow();
        assertThat(ref.name()).isEqualTo("Payments");
        assertThat(ref.owningTeam()).isEqualTo(team);
        assertThat(ref.onCall().tool()).isEqualTo(com.firebreak.people.api.OnCallTool.PAGERDUTY);
        assertThat(ref.onCall().externalId()).isEqualTo("PX1");
    }

    @Test
    void serviceWithoutReferenceOrOwnerHasNulls() {
        ServiceId id = new ServiceId(UUID.randomUUID());
        when(catalog.find(org, id)).thenReturn(Optional.of(view(id, null, null)));
        var ref = adapter.service(org, id).orElseThrow();
        assertThat(ref.owningTeam()).isNull();
        assertThat(ref.onCall()).isNull();
    }

    @Test
    void unknownServiceIsEmpty() {
        ServiceId id = new ServiceId(UUID.randomUUID());
        when(catalog.find(org, id)).thenReturn(Optional.empty());
        assertThat(adapter.service(org, id)).isEmpty();
    }

    @Test
    void everyCatalogToolMapsToAPeopleTool() {
        for (OnCallTool t : OnCallTool.values()) {
            assertThat(CatalogAdapter.toRef(new OnCallReference(t, "x", null)).tool().name()).isEqualTo(t.name());
        }
        assertThat(CatalogAdapter.toRef(null)).isNull();
    }

    @Test
    void relatedServicesExcludeTheServiceItself() {
        ServiceId id = new ServiceId(UUID.randomUUID());
        ServiceId up = new ServiceId(UUID.randomUUID());
        when(suggestions.contactsFor(org, Set.of(id), ResponderSuggestions.MAX_DEPTH)).thenReturn(List.of(
                new ServiceContact(id, "self", Tier.TIER_1, Relation.AFFECTED, 0, null, Optional.empty()),
                new ServiceContact(up, "up", Tier.TIER_2, Relation.UPSTREAM, 1, null, Optional.empty())));
        assertThat(adapter.relatedServices(org, id)).containsExactly(up);
    }
}
