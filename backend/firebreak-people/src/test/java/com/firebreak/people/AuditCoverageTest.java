package com.firebreak.people;

import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.common.AuditEvent;
import com.firebreak.people.api.AckSource;
import com.firebreak.people.api.NewRoleDefinition;
import com.firebreak.people.api.PageChannel;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import com.firebreak.people.api.PeopleSettings;
import com.firebreak.people.api.RoleDefinitionChanges;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-EVT-015, NFR-008: every assignment, page, settings and role-definition change leaves exactly one AuditEvent. */
class AuditCoverageTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
        f.roles.seed(f.w.orgA);
        f.events.clear();
    }

    private List<AuditEvent> audits() {
        return f.events.of(AuditEvent.class);
    }

    private AuditEvent only(String entityType) {
        List<AuditEvent> a = audits().stream().filter(e -> e.entityType().equals(entityType)).toList();
        assertThat(a).hasSize(1);
        return a.get(0);
    }

    @Test
    void roleDefinitionCreateUpdateArchive() {
        var r = f.roles.create(f.w.orgA, new NewRoleDefinition("Liaison", "d", null));
        AuditEvent created = only("RoleDefinition");
        assertThat(created.action()).isEqualTo(AuditEvent.Action.CREATED);
        assertThat(created.entityId()).isEqualTo(r.id().value().toString());
        assertThat(created.before()).isNull();
        assertThat(created.after()).contains("liaison");
        assertThat(created.actor()).isEqualTo(f.caller.actor());
        f.events.clear();
        f.roles.update(r.id(), new RoleDefinitionChanges(null, "Voice", null, null));
        AuditEvent updated = only("RoleDefinition");
        assertThat(updated.action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(updated.before()).contains("Liaison");
        assertThat(updated.after()).contains("Voice");
        f.events.clear();
        f.roles.archive(r.id());
        assertThat(only("RoleDefinition").after()).contains("\"archived\":true");
    }

    @Test
    void roleAssignmentAssignReassignHandoverUnassign() {
        var scribe = f.roles.requireKey(f.w.orgA, "SCRIBE").id();
        f.assignments.assign(f.w.inc1, scribe, f.w.bob, null);
        assertThat(only("RoleAssignment").action()).isEqualTo(AuditEvent.Action.CREATED);
        f.events.clear();
        f.assignments.assign(f.w.inc1, scribe, f.w.carol, null);
        AuditEvent re = only("RoleAssignment");
        assertThat(re.action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(re.before()).contains(f.w.bob.value().toString());
        assertThat(re.after()).contains(f.w.carol.value().toString());
        f.events.clear();
        f.assignments.handOver(f.w.inc1, scribe, f.w.dan, "note");
        assertThat(only("RoleAssignment").after()).contains("note");
        f.events.clear();
        f.assignments.unassign(f.w.inc1, scribe);
        assertThat(only("RoleAssignment").after()).contains("UNASSIGNED");
    }

    @Test
    void noOpAssignmentLeavesNoAudit() {
        var scribe = f.roles.requireKey(f.w.orgA, "SCRIBE").id();
        f.assignments.assign(f.w.inc1, scribe, f.w.bob, null);
        f.events.clear();
        f.assignments.assign(f.w.inc1, scribe, f.w.bob, null);
        f.assignments.unassign(f.w.inc1, f.roles.requireKey(f.w.orgA, "TECH_LEAD").id());
        assertThat(audits()).isEmpty();
    }

    @Test
    void settingsChange() {
        f.settings.update(f.w.orgA, new PeopleSettings(List.of(PageChannel.SMS), Duration.ofMinutes(2), null));
        AuditEvent a = only("PeopleSettings");
        assertThat(a.after()).contains("SMS");
        assertThat(a.entityId()).isEqualTo(f.w.orgA.value().toString());
    }

    @Test
    void pageCreatedAndCancelledAreAudited() {
        PageView p = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        assertThat(audits().stream().filter(e -> e.entityType().equals("Page") && e.action() == AuditEvent.Action.CREATED)).hasSize(1);
        f.events.clear();
        f.paging.cancel(p.id());
        AuditEvent c = only("Page");
        assertThat(c.action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(c.after()).contains("CANCELLED");
    }

    @Test
    void acknowledgementIsAudited() {
        PageView p = f.paging.page(f.w.inc1, PageTarget.person(f.w.bob), PageOptions.none());
        f.events.clear();
        f.w.as(f.w.bob);
        f.paging.acknowledge(p.id(), f.w.bob, AckSource.WEB);
        assertThat(audits().stream().filter(e -> e.entityType().equals("Page"))).hasSize(1);
        f.events.clear();
        f.paging.acknowledge(p.id(), f.w.bob, AckSource.WEB);
        assertThat(audits()).isEmpty();
    }

    @Test
    void rejectedChangesAreNotAudited() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> f.roles.create(f.w.orgA, new NewRoleDefinition(" ", null, null)))
                .isInstanceOf(com.firebreak.common.ValidationException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> f.settings.update(f.w.orgA, new PeopleSettings(List.of(), Duration.ofMinutes(2), null)))
                .isInstanceOf(com.firebreak.common.ValidationException.class);
        assertThat(audits()).isEmpty();
    }
}
