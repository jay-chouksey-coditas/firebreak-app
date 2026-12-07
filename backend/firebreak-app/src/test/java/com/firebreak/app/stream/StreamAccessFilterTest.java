package com.firebreak.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.app.security.AuthMethod;
import com.firebreak.app.security.FirebreakAuthentication;
import com.firebreak.common.Actor;
import com.firebreak.common.IncidentId;
import com.firebreak.common.OrgId;
import com.firebreak.common.UserId;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

/** TC-APP-STR-004, 011, 012, 013, 020, 021, 022: the per-message access decision. */
class StreamAccessFilterTest {

    private final Set<UUID> viewable = ConcurrentHashMap.newKeySet();
    private final StreamAccessFilter filter = new StreamAccessFilter((org, actor, incident) -> viewable.contains(incident.value()));

    private final OrgId orgA = new OrgId(UUID.randomUUID());
    private final OrgId orgB = new OrgId(UUID.randomUUID());
    private final FirebreakAuthentication userA = new FirebreakAuthentication(orgA, new Actor.UserActor(new UserId(UUID.randomUUID())),
            AuthMethod.SESSION, OrgRole.RESPONDER, false);

    private PushMessage onIncident(OrgId org, UUID incident) {
        return new PushMessage(UUID.randomUUID(), Topic.incident(incident), org, "X", incident, null);
    }

    private PushMessage onOrg(OrgId topicOrg, OrgId messageOrg, UUID incidentOrNull) {
        return new PushMessage(UUID.randomUUID(), Topic.org(topicOrg.value()), messageOrg, "X", incidentOrNull, null);
    }

    @Test
    void aVisibleIncidentMessageIsDeliveredAndARestrictedOneIsNot() {
        UUID standard = UUID.randomUUID();
        UUID restricted = UUID.randomUUID();
        viewable.add(standard);

        assertThat(filter.mayReceive(userA, onIncident(orgA, standard))).isTrue();
        assertThat(filter.mayReceive(userA, onIncident(orgA, restricted))).isFalse();
    }

    @Test
    void orgFeedHidesMessagesAboutIncidentsTheCallerCannotView() {
        UUID restricted = UUID.randomUUID();
        UUID standard = UUID.randomUUID();
        viewable.add(standard);

        assertThat(filter.mayReceive(userA, onOrg(orgA, orgA, null))).isTrue();
        assertThat(filter.mayReceive(userA, onOrg(orgA, orgA, standard))).isTrue();
        assertThat(filter.mayReceive(userA, onOrg(orgA, orgA, restricted))).isFalse();
    }

    @Test
    void otherTenantsNeverReceiveAnything() {
        UUID incident = UUID.randomUUID();
        viewable.add(incident);

        assertThat(filter.mayReceive(userA, onOrg(orgB, orgB, null))).isFalse();
        assertThat(filter.mayReceive(userA, onIncident(orgB, incident))).isFalse();
        // a subscription to another org topic receiving a message of its own org is still refused
        assertThat(filter.mayReceive(userA, onOrg(orgB, orgA, null))).isFalse();
    }

    @Test
    void accessChangesTakeEffectOnTheNextMessage() {
        UUID incident = UUID.randomUUID();
        viewable.add(incident);
        assertThat(filter.mayReceive(userA, onIncident(orgA, incident))).isTrue();

        viewable.remove(incident); // member removed, or incident made restricted
        assertThat(filter.mayReceive(userA, onIncident(orgA, incident))).isFalse();

        viewable.add(incident); // made standard again
        assertThat(filter.mayReceive(userA, onIncident(orgA, incident))).isTrue();
    }

    @Test
    void anApiKeyActorGoesThroughTheSamePort() {
        FirebreakAuthentication key = new FirebreakAuthentication(orgA, new Actor.IntegrationActor("api-key:k"),
                AuthMethod.API_KEY, OrgRole.ADMIN, false);
        UUID incident = UUID.randomUUID();

        assertThat(new StreamAccessFilter(new DenyAllIncidentVisibility()).mayReceive(key, onIncident(orgA, incident))).isFalse();
        assertThat(new StreamAccessFilter(new DenyAllIncidentVisibility()).mayReceive(key, onOrg(orgA, orgA, null))).isTrue();
        assertThat(new IncidentId(incident)).isNotNull();
    }
}
