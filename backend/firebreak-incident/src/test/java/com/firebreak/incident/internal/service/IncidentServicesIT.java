package com.firebreak.incident.internal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.admin.api.Capability;
import com.firebreak.admin.api.PageRequest;
import com.firebreak.admin.api.spi.AuditEntryRef;
import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.IncidentId;
import com.firebreak.common.NotFoundException;
import com.firebreak.incident.api.AlertSource;
import com.firebreak.incident.api.AlertState;
import com.firebreak.incident.api.DeclareIncident;
import com.firebreak.incident.api.DeclineReason;
import com.firebreak.incident.api.IncidentFilter;
import com.firebreak.incident.api.IncidentState;
import com.firebreak.incident.api.IncidentView;
import com.firebreak.incident.api.IngestAlert;
import com.firebreak.incident.api.MemberSource;
import com.firebreak.incident.api.ReportProblem;
import com.firebreak.incident.api.TriageItemView;
import com.firebreak.incident.api.Visibility;
import com.firebreak.incident.api.events.IncidentDeclared;
import com.firebreak.incident.api.events.IncidentStateChanged;
import com.firebreak.incident.support.IncidentFixture;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IncidentServicesIT {

    IncidentFixture f;

    @BeforeEach
    void setUp() {
        f = new IncidentFixture();
    }

    private IngestAlert alert(String fp, AlertState state) {
        return new IngestAlert(AlertSource.GENERIC_WEBHOOK, fp, "High latency", "d", state, null, Map.of(), "{}", Set.of(f.svc1), null);
    }

    private static AuditEntryRef entry(IncidentId id) {
        return new AuditEntryRef("Incident", id.value().toString(), null);
    }

    @Test
    void seedingGivesDefaultSeveritiesAndTypes() {
        assertThat(f.severities.list(false)).extracting(s -> s.key()).containsExactly("SEV1", "SEV2", "SEV3", "SEV4");
        assertThat(f.sev1.pirRequired()).isTrue();
        assertThat(f.sev3.pirRequired()).isFalse();
        assertThat(f.seeder.seed(f.orgA)).isFalse();
    }

    @Test
    void declareNumbersPerOrgAndPublishesEvent() {
        IncidentView a = f.declareStandard("one");
        IncidentView b = f.declaration.declare(f.declare("two", f.sev3, f.typeOutage, Visibility.STANDARD));
        assertThat(a.number()).isEqualTo(1L);
        assertThat(b.number()).isEqualTo(2L);
        assertThat(a.state()).isEqualTo(IncidentState.DECLARED);
        assertThat(f.events.of(IncidentDeclared.class)).hasSize(2);
        f.as(f.orgB, f.adminId);
        var sevB = f.severities.list(false).get(2);
        IncidentView other = f.declaration.declare(new DeclareIncident("x", sevB.id(), null, Set.of(), null, null, null, null, null));
        assertThat(other.number()).isEqualTo(1L);
    }

    @Test
    void viewerCannotDeclare() {
        f.as(f.viewerId);
        assertThatThrownBy(() -> f.declaration.declare(f.declare("x", f.sev3, f.typeOutage, Visibility.STANDARD)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void lifecycleTransitionsAndVersionConflict() {
        IncidentView v = f.declareStandard("t");
        IncidentView inv = f.lifecycle.transition(v.id(), IncidentState.INVESTIGATING, null, false, v.version());
        assertThat(inv.state()).isEqualTo(IncidentState.INVESTIGATING);
        assertThatThrownBy(() -> f.lifecycle.transition(v.id(), IncidentState.MITIGATED, null, false, v.version()))
                .isInstanceOf(ConflictException.class);
        IncidentView res = f.lifecycle.transition(v.id(), IncidentState.RESOLVED, null, false, inv.version());
        assertThat(res.timestamps().resolvedAt()).isNotNull();
        assertThatThrownBy(() -> f.lifecycle.transition(v.id(), IncidentState.CLOSED, null, false, res.version()))
                .isInstanceOf(RuntimeException.class);
        assertThat(f.events.of(IncidentStateChanged.class)).hasSize(2);
    }

    @Test
    void closeWithoutPirOnlyWhenNotRequired() {
        IncidentView low = f.declareStandard("low");
        IncidentView r = f.lifecycle.transition(low.id(), IncidentState.RESOLVED, null, false, low.version());
        assertThat(f.lifecycle.isPirRequired(low.id())).isFalse();
        IncidentView closed = f.lifecycle.closeWithoutPir(low.id(), "n", r.version());
        assertThat(closed.state()).isEqualTo(IncidentState.CLOSED);
        assertThat(closed.closedWithoutPir()).isTrue();

        f.asResponder();
        IncidentView high = f.declaration.declare(f.declare("high", f.sev1, f.typeOutage, Visibility.STANDARD));
        IncidentView hr = f.lifecycle.transition(high.id(), IncidentState.RESOLVED, null, false, high.version());
        assertThat(f.lifecycle.isPirRequired(high.id())).isTrue();
        assertThatThrownBy(() -> f.lifecycle.closeWithoutPir(high.id(), "n", hr.version())).isInstanceOf(ConflictException.class);
    }

    @Test
    void restrictedIsHiddenFromNonMembers() {
        f.asResponder();
        IncidentView r = f.declaration.declare(f.declare("secret", f.sev1, f.typeSecurity, Visibility.RESTRICTED));
        f.as(f.responder2Id);
        assertThatThrownBy(() -> f.query.get(r.id())).isInstanceOf(NotFoundException.class);
        assertThat(f.query.list(new IncidentFilter(null, null, null, null, null), new PageRequest(0, 50)).items()).isEmpty();
        assertThat(f.access.canView(r.id(), f.responder2Id)).isFalse();
        f.asResponder();
        f.membership.addMember(r.id(), f.responder2Id, MemberSource.INVITED);
        f.as(f.responder2Id);
        assertThat(f.query.get(r.id()).title()).isEqualTo("secret");
        assertThat(f.access.canView(r.id(), f.responder2Id)).isTrue();
    }

    @Test
    void breakGlassOnlyForAdminsAndOnlyRestricted() {
        f.asResponder();
        IncidentView r = f.declaration.declare(f.declare("secret", f.sev1, f.typeSecurity, Visibility.RESTRICTED));
        IncidentView std = f.declaration.declare(f.declare("std", f.sev3, f.typeOutage, Visibility.STANDARD));
        f.as(f.responder2Id);
        assertThatThrownBy(() -> f.membership.breakGlassJoin(r.number(), "why")).isInstanceOf(NotFoundException.class);
        f.asAdmin();
        assertThatThrownBy(() -> f.membership.breakGlassJoin(std.number(), "why")).isInstanceOf(NotFoundException.class);
        assertThat(f.membership.breakGlassJoin(r.number(), "need access").source()).isEqualTo(MemberSource.BREAK_GLASS);
        assertThat(f.query.get(r.id()).title()).isEqualTo("secret");
    }

    @Test
    void lastMemberOfRestrictedCannotBeRemoved() {
        f.asResponder();
        IncidentView r = f.declaration.declare(f.declare("secret", f.sev1, f.typeSecurity, Visibility.RESTRICTED));
        assertThatThrownBy(() -> f.membership.removeMember(r.id(), f.responderId)).isInstanceOf(ConflictException.class);
    }

    @Test
    void alertIngestOpensTriageItemAndDedupes() {
        Actor.IntegrationActor grafana = new Actor.IntegrationActor("grafana");
        f.policy.integration(f.orgA, grafana, Capability.VIEW_INCIDENTS, Capability.DECLARE_INCIDENT);
        f.currentOrg = f.orgA;
        f.current = grafana;
        var a1 = f.triage.ingest(alert("fp1", AlertState.FIRING));
        var a2 = f.triage.ingest(alert("fp1", AlertState.FIRING));
        assertThat(a1).isNotNull();
        assertThat(a2.id()).isEqualTo(a1.id());
        f.asAdmin();
        var inbox = f.triage.listOpen(new PageRequest(0, 25));
        assertThat(inbox.items()).hasSize(1);
        assertThat(inbox.items().get(0).alerts()).hasSize(1);
    }

    @Test
    void reportPromoteDismissAndMerge() {
        f.as(f.viewerId);
        TriageItemView t = f.triage.report(new ReportProblem("Odd", "text", Set.of(f.svc1), null, null));
        f.asResponder();
        IncidentView promoted = f.triage.promote(t.id(), f.sev3.id(), null, f.typeOutage.id(), Visibility.STANDARD, null);
        assertThat(promoted.state()).isEqualTo(IncidentState.DECLARED);
        assertThat(promoted.number()).isNotNull();

        f.as(f.viewerId);
        TriageItemView t2 = f.triage.report(new ReportProblem("Dup", "text", Set.of(f.svc1), null, null));
        f.asResponder();
        f.triage.dismiss(t2.id(), DeclineReason.NOT_AN_INCIDENT, "no");
        assertThat(f.triage.listOpen(new PageRequest(0, 25)).items()).isEmpty();

        f.as(f.viewerId);
        TriageItemView t3 = f.triage.report(new ReportProblem("Dup2", "text", Set.of(f.svc1), null, null));
        f.asResponder();
        f.triage.merge(t3.id(), promoted.id());
        assertThat(f.triage.listOpen(new PageRequest(0, 25)).items()).isEmpty();
    }

    @Test
    void auditFilterHidesRestrictedFromNonMembers() {
        f.asResponder();
        IncidentView r = f.declaration.declare(f.declare("secret", f.sev1, f.typeSecurity, Visibility.RESTRICTED));
        IncidentView std = f.declaration.declare(f.declare("std", f.sev3, f.typeOutage, Visibility.STANDARD));
        assertThat(f.auditFilter.visible(f.orgA, f.adminId, entry(r.id()))).isFalse();
        assertThat(f.auditFilter.visible(f.orgA, f.responderId, entry(r.id()))).isTrue();
        assertThat(f.auditFilter.visible(f.orgA, f.adminId, entry(std.id()))).isTrue();
        assertThat(f.auditFilter.visible(f.orgA, f.adminId, new AuditEntryRef("Severity", UUID.randomUUID().toString(), null))).isTrue();
    }
}
