package com.firebreak.people.internal.assignment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.Actor;
import com.firebreak.common.AuditEvent;
import com.firebreak.common.ConflictException;
import com.firebreak.common.ForbiddenException;
import com.firebreak.common.NotFoundException;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.NewRoleDefinition;
import com.firebreak.people.api.RoleAssignmentKind;
import com.firebreak.people.api.RoleAssignmentView;
import com.firebreak.people.api.RoleDefinition;
import com.firebreak.people.api.RoleDefinitionId;
import com.firebreak.people.api.RoleEndReason;
import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.events.RoleAssigned;
import com.firebreak.people.api.events.RoleHandedOver;
import com.firebreak.people.api.events.RoleUnassigned;
import com.firebreak.people.internal.port.IncidentPort;
import com.firebreak.people.testsupport.PeopleFixture;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-ROLE-001..019, 030..042, 050..063; ROLEDEF-034. */
class RoleAssignmentServiceTest {

    PeopleFixture f;
    RoleDefinition ic;
    RoleDefinition comms;
    RoleDefinition scribe;
    RoleDefinition tech;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.alice);
        List<RoleDefinition> roles = f.roles.list(f.w.orgA, false);
        ic = roles.get(0);
        comms = roles.get(1);
        scribe = roles.get(2);
        tech = roles.get(3);
        f.events.clear();
    }

    private long audits() {
        return f.events.of(AuditEvent.class).stream().filter(a -> a.entityType().equals("RoleAssignment")).count();
    }

    @Test
    void assignEmptyRole() {
        RoleAssignmentView v = f.assignments.assign(f.w.inc1, comms.id(), f.w.bob, "bob knows the customers");
        assertThat(v.kind()).isEqualTo(RoleAssignmentKind.ASSIGNED);
        assertThat(v.userId()).isEqualTo(f.w.bob);
        assertThat(v.assignedBy()).isEqualTo(new Actor.UserActor(f.w.alice));
        assertThat(v.assignedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(v.handoverNote()).isEqualTo("bob knows the customers");
        assertThat(f.events.of(RoleAssigned.class)).singleElement().satisfies(e -> {
            assertThat(e.roleKey()).isEqualTo("COMMS_LEAD");
            assertThat(e.userId()).isEqualTo(f.w.bob);
            assertThat(e.previousUserId()).isNull();
            assertThat(e.kind()).isEqualTo(RoleAssignmentKind.ASSIGNED);
            assertThat(e.note()).isEqualTo("bob knows the customers");
        });
        assertThat(audits()).isEqualTo(1);
        // the holder gets incident membership (FR-DEC-07)
        assertThat(f.w.incidents.memberCalls).singleElement().satisfies(c -> {
            assertThat(c.user()).isEqualTo(f.w.bob);
            assertThat(c.reason()).isEqualTo(IncidentPort.MemberReason.ROLE_ASSIGNED);
        });
    }

    @Test
    void reassignHeldRoleEndsTheOldRow() {
        f.assignments.assign(f.w.inc1, comms.id(), f.w.bob, null);
        f.clock.advance(java.time.Duration.ofMinutes(5));
        f.events.clear();
        RoleAssignmentView v = f.assignments.assign(f.w.inc1, comms.id(), f.w.carol, "bob off shift");
        assertThat(v.kind()).isEqualTo(RoleAssignmentKind.REASSIGNED);
        assertThat(v.handoverNote()).isEqualTo("bob off shift");
        List<RoleAssignmentView> history = f.assignments.history(f.w.inc1);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).endedReason()).isEqualTo(RoleEndReason.REPLACED);
        assertThat(history.get(0).endedAt()).isEqualTo(PeopleFixture.T0.plus(java.time.Duration.ofMinutes(5)));
        assertThat(history).filteredOn(h -> h.endedAt() == null).hasSize(1);
        assertThat(f.events.of(RoleAssigned.class)).singleElement().satisfies(e -> {
            assertThat(e.previousUserId()).isEqualTo(f.w.bob);
            assertThat(e.kind()).isEqualTo(RoleAssignmentKind.REASSIGNED);
        });
        // without a note
        RoleAssignmentView again = f.assignments.assign(f.w.inc1, comms.id(), f.w.dan, null);
        assertThat(again.handoverNote()).isNull();
    }

    @Test
    void reassignIcFromTheDeclarer() {
        assertThat(f.assignments.assignDefaultIc(f.w.orgA, f.w.inc1, f.w.alice, new Actor.UserActor(f.w.alice))).isTrue();
        f.events.clear();
        f.assignments.assign(f.w.inc1, ic.id(), f.w.bob, null);
        assertThat(f.assignments.history(f.w.inc1)).extracting(RoleAssignmentView::kind, RoleAssignmentView::endedReason)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(RoleAssignmentKind.DEFAULT_DECLARER, RoleEndReason.REPLACED),
                        org.assertj.core.groups.Tuple.tuple(RoleAssignmentKind.REASSIGNED, null));
        assertThat(f.events.of(RoleAssigned.class).get(0).previousUserId()).isEqualTo(f.w.alice);
    }

    @Test
    void assigningANonParticipantMakesThemOneAndAnExistingParticipantGetsNoNewSession() {
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.carol, null);
        assertThat(f.events.of(ParticipantJoined.class)).singleElement().satisfies(e -> {
            assertThat(e.userId()).isEqualTo(f.w.carol);
            assertThat(e.joinSource()).isEqualTo(JoinSource.ROLE);
        });
        f.events.clear();
        f.assignments.assign(f.w.inc1, tech.id(), f.w.carol, null);
        assertThat(f.events.of(ParticipantJoined.class)).isEmpty();
        assertThat(f.participants.list(f.w.inc1)).singleElement().satisfies(p -> {
            assertThat(p.sessions()).hasSize(1);
            assertThat(p.currentRoleKeys()).containsExactly("SCRIBE", "TECH_LEAD");
        });
    }

    @Test
    void onePersonHoldsSeveralRoles() {
        f.assignments.assign(f.w.inc1, ic.id(), f.w.bob, null);
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        assertThat(f.assignments.current(f.w.inc1)).filteredOn(v -> f.w.bob.equals(v.userId())).extracting(RoleAssignmentView::roleKey)
                .containsExactly("IC", "SCRIBE");
    }

    @Test
    void customRolesCanBeAssigned() {
        RoleDefinition liaison = f.roles.create(f.w.orgA, new NewRoleDefinition("Liaison", "", null));
        f.events.clear();
        f.assignments.assign(f.w.inc1, liaison.id(), f.w.bob, null);
        assertThat(f.events.of(RoleAssigned.class).get(0).roleKey()).isEqualTo("liaison");
    }

    @Test
    void handoverRequiresANote() {
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        f.events.clear();
        for (String note : new String[] {null, "", "   \n\t"}) {
            assertThatThrownBy(() -> f.assignments.handOver(f.w.inc1, scribe.id(), f.w.carol, note)).isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(((ValidationException) e).details()).anyMatch(d -> d.startsWith("note")));
        }
        assertThat(f.events.all()).isEmpty();
        assertThat(f.assignments.holderOf(f.w.inc1, "SCRIBE")).contains(f.w.bob);
    }

    @Test
    void handoverRecordsFromToNoteAndTime() {
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        f.events.clear();
        f.w.as(f.w.bob);
        f.clock.advance(java.time.Duration.ofMinutes(10));
        RoleAssignmentView v = f.assignments.handOver(f.w.inc1, scribe.id(), f.w.carol, "notes are in the doc");
        assertThat(v.kind()).isEqualTo(RoleAssignmentKind.HANDOVER);
        assertThat(v.handoverNote()).isEqualTo("notes are in the doc");
        assertThat(f.events.of(RoleHandedOver.class)).singleElement().satisfies(e -> {
            assertThat(e.fromUserId()).isEqualTo(f.w.bob);
            assertThat(e.toUserId()).isEqualTo(f.w.carol);
            assertThat(e.note()).isEqualTo("notes are in the doc");
            assertThat(e.shiftHandoverId()).isNull();
            assertThat(e.roleKey()).isEqualTo("SCRIBE");
        });
        assertThat(f.events.of(RoleAssigned.class)).isEmpty();
        assertThat(f.assignments.history(f.w.inc1).get(0).endedReason()).isEqualTo(RoleEndReason.REPLACED);
        assertThat(audits()).isEqualTo(1);
    }

    @Test
    void icAndAdminMayHandOverARoleTheyDoNotHold() {
        f.assignments.assign(f.w.inc1, ic.id(), f.w.alice, null);
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        f.assignments.assign(f.w.inc1, tech.id(), f.w.bob, null);
        f.w.as(f.w.carol);
        assertThatThrownBy(() -> f.assignments.handOver(f.w.inc1, scribe.id(), f.w.dan, "x")).isInstanceOf(ForbiddenException.class);
        // the IC who is not an org admin
        f.w.as(f.w.alice);
        f.assignments.assign(f.w.inc1, ic.id(), f.w.dan, null);
        f.w.as(f.w.dan);
        assertThat(f.assignments.handOver(f.w.inc1, scribe.id(), f.w.carol, "ic takes over").userId()).isEqualTo(f.w.carol);
        // an Admin who is neither holder nor IC
        f.w.as(f.w.alice);
        assertThat(f.assignments.handOver(f.w.inc1, tech.id(), f.w.carol, "admin move").userId()).isEqualTo(f.w.carol);
    }

    @Test
    void icHandoverKeepsExactlyOneIc() {
        f.assignments.assign(f.w.inc1, ic.id(), f.w.alice, null);
        f.assignments.handOver(f.w.inc1, ic.id(), f.w.bob, "going home");
        assertThat(f.assignments.current(f.w.inc1)).filteredOn(v -> v.roleKey().equals("IC")).singleElement()
                .satisfies(v -> assertThat(v.userId()).isEqualTo(f.w.bob));
        assertThat(f.assignments.history(f.w.inc1)).filteredOn(h -> h.endedAt() == null && h.roleKey().equals("IC")).hasSize(1);
    }

    @Test
    void unassignNonIcRole() {
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        f.events.clear();
        f.assignments.unassign(f.w.inc1, scribe.id());
        assertThat(f.assignments.history(f.w.inc1).get(0).endedReason()).isEqualTo(RoleEndReason.UNASSIGNED);
        assertThat(f.events.of(RoleUnassigned.class)).singleElement().satisfies(e -> assertThat(e.userId()).isEqualTo(f.w.bob));
        assertThat(f.assignments.holderOf(f.w.inc1, "SCRIBE")).isEmpty();
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.bob)).isTrue();
        assertThat(audits()).isEqualTo(1);
        // unassigning an empty role does nothing and publishes nothing; handing one over is a conflict
        f.events.clear();
        f.assignments.unassign(f.w.inc1, scribe.id());
        assertThat(f.events.all()).isEmpty();
        assertThatThrownBy(() -> f.assignments.handOver(f.w.inc1, scribe.id(), f.w.carol, "n")).isInstanceOf(ConflictException.class);
    }

    @Test
    void unassigningTheIcOfAnOpenIncidentConflictsButIsAllowedOnceItEnded() {
        f.assignments.assign(f.w.inc1, ic.id(), f.w.bob, null);
        f.events.clear();
        assertThatThrownBy(() -> f.assignments.unassign(f.w.inc1, ic.id())).isInstanceOf(ConflictException.class);
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.bob);
        assertThat(f.events.all()).isEmpty();
        f.w.incidents.end(f.w.inc1);
        f.assignments.unassign(f.w.inc1, ic.id());
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).isEmpty();
        assertThat(f.events.of(RoleUnassigned.class)).hasSize(1);
    }

    @Test
    void currentHistoryAndHolderOf() {
        f.assignments.assign(f.w.inc1, comms.id(), f.w.bob, null);
        f.clock.advance(java.time.Duration.ofMinutes(1));
        f.assignments.assign(f.w.inc1, comms.id(), f.w.carol, "n");
        f.clock.advance(java.time.Duration.ofMinutes(1));
        f.assignments.handOver(f.w.inc1, comms.id(), f.w.dan, "h");
        List<RoleAssignmentView> history = f.assignments.history(f.w.inc1);
        assertThat(history).extracting(RoleAssignmentView::kind)
                .containsExactly(RoleAssignmentKind.ASSIGNED, RoleAssignmentKind.REASSIGNED, RoleAssignmentKind.HANDOVER);
        assertThat(history).extracting(RoleAssignmentView::handoverNote).containsExactly(null, "n", "h");
        assertThat(history).extracting(RoleAssignmentView::assignedAt).isSorted();
        List<RoleAssignmentView> current = f.assignments.current(f.w.inc1);
        assertThat(current).extracting(RoleAssignmentView::roleKey).containsExactly("IC", "COMMS_LEAD", "SCRIBE", "TECH_LEAD");
        assertThat(current).filteredOn(v -> v.userId() != null).singleElement().satisfies(v -> assertThat(v.userId()).isEqualTo(f.w.dan));
        assertThat(current).filteredOn(v -> v.userId() == null).hasSize(3);
        assertThat(f.assignments.holderOf(f.w.inc1, "COMMS_LEAD")).contains(f.w.dan);
        f.assignments.unassign(f.w.inc1, comms.id());
        assertThat(f.assignments.holderOf(f.w.inc1, "COMMS_LEAD")).isEmpty();
        // archived roles are not slots any more but stay in the history
        RoleDefinition liaison = f.roles.create(f.w.orgA, new NewRoleDefinition("Liaison", "", null));
        f.assignments.assign(f.w.inc1, liaison.id(), f.w.bob, null);
        f.roles.archive(liaison.id());
        assertThat(f.assignments.current(f.w.inc1)).extracting(RoleAssignmentView::roleKey).doesNotContain("liaison");
        assertThat(f.assignments.history(f.w.inc1)).extracting(RoleAssignmentView::roleName).contains("Liaison");
    }

    @Test
    void assignmentsAreNeverDeleted() {
        UserId[] users = {f.w.bob, f.w.carol, f.w.dan, f.w.bob, f.w.carol, f.w.dan};
        for (UserId u : users) {
            f.assignments.assign(f.w.inc1, scribe.id(), u, null);
        }
        List<RoleAssignmentView> history = f.assignments.history(f.w.inc1);
        assertThat(history).hasSize(6);
        assertThat(history).filteredOn(h -> h.endedReason() == RoleEndReason.REPLACED).hasSize(5);
        assertThat(history).filteredOn(h -> h.endedAt() == null).hasSize(1);
    }

    @Test
    void sameHolderIsANoOp() {
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        f.events.clear();
        RoleAssignmentView v = f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, "again");
        assertThat(v.userId()).isEqualTo(f.w.bob);
        assertThat(f.events.all()).isEmpty();
        assertThat(f.assignments.history(f.w.inc1)).hasSize(1);
    }

    @Test
    void invalidInputsAreRejectedWithoutSideEffects() {
        f.events.clear();
        assertThatThrownBy(() -> f.assignments.assign(f.w.inc1, scribe.id(), f.w.zoe, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.assignments.assign(f.w.inc1, scribe.id(), new UserId(UUID.randomUUID()), null))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.assignments.assign(f.w.inc1, scribe.id(), f.w.rita, null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.assignments.assign(f.w.inc1, new RoleDefinitionId(UUID.randomUUID()), f.w.bob, null))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.assignments.assign(f.w.incB, scribe.id(), f.w.bob, null)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, "x".repeat(2001))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.assignments.assign(f.w.incRes, scribe.id(), f.w.bob, null)).isInstanceOf(ConflictException.class);
        RoleDefinition liaison = f.roles.create(f.w.orgA, new NewRoleDefinition("Liaison", "", null));
        f.roles.archive(liaison.id());
        assertThatThrownBy(() -> f.assignments.assign(f.w.inc1, liaison.id(), f.w.bob, null)).isInstanceOf(ValidationException.class);
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        assertThatThrownBy(() -> f.assignments.handOver(f.w.inc1, scribe.id(), f.w.bob, "self")).isInstanceOf(ValidationException.class);
        assertThat(f.events.of(RoleAssigned.class)).hasSize(1);
        assertThat(audits()).isEqualTo(1);
    }

    @Test
    void unicodeAndLongNotesRoundTrip() {
        String unicode = "Notiz — 引き継ぎ 🚒";
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, unicode);
        assertThat(f.assignments.history(f.w.inc1).get(0).handoverNote()).isEqualTo(unicode);
        String max = "n".repeat(RoleAssignmentServiceImpl.NOTE_MAX);
        assertThat(f.assignments.assign(f.w.inc1, scribe.id(), f.w.carol, max).handoverNote()).hasSize(2000);
    }

    @Test
    void restrictedIncidentHolderBecomesMember() {
        f.assignments.assign(f.w.incR, scribe.id(), f.w.bob, null);
        f.w.incidents.memberCalls.clear();
        f.assignments.assign(f.w.incR, tech.id(), f.w.bob, null);
        assertThat(f.w.incidents.memberCalls).singleElement().satisfies(c -> assertThat(c.reason()).isEqualTo(IncidentPort.MemberReason.ROLE_ASSIGNED));
    }

    @Test
    void defaultIcIsIdempotentAndNeverResetsAReassignedIc() {
        Actor declarer = new Actor.UserActor(f.w.alice);
        assertThat(f.assignments.assignDefaultIc(f.w.orgA, f.w.inc1, f.w.alice, declarer)).isTrue();
        assertThat(f.assignments.assignDefaultIc(f.w.orgA, f.w.inc1, f.w.alice, declarer)).isFalse();
        f.assignments.assign(f.w.inc1, ic.id(), f.w.bob, null);
        assertThat(f.assignments.assignDefaultIc(f.w.orgA, f.w.inc1, f.w.alice, declarer)).isFalse();
        assertThat(f.assignments.holderOf(f.w.inc1, "IC")).contains(f.w.bob);
        assertThat(f.participants.list(f.w.inc1)).filteredOn(p -> p.userId().equals(f.w.alice)).singleElement()
                .satisfies(p -> assertThat(p.joinSource()).isEqualTo(JoinSource.DECLARER));
        // the declarer already is a member: no membership call for the default IC
        assertThat(f.w.incidents.memberCalls).noneMatch(c -> c.user().equals(f.w.alice));
    }

    @Test
    void auditEventsCarryBeforeAndAfter() {
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
        f.assignments.assign(f.w.inc1, scribe.id(), f.w.carol, null);
        List<AuditEvent> audits = f.events.of(AuditEvent.class).stream().filter(a -> a.entityType().equals("RoleAssignment")).toList();
        assertThat(audits).hasSize(2);
        assertThat(audits.get(0).action()).isEqualTo(AuditEvent.Action.CREATED);
        assertThat(audits.get(0).before()).isNull();
        assertThat(audits.get(1).action()).isEqualTo(AuditEvent.Action.UPDATED);
        assertThat(audits.get(1).before()).contains(f.w.bob.value().toString());
        assertThat(audits.get(1).after()).contains(f.w.carol.value().toString());
    }

    /** Review Focus 1: two people claiming an empty IC never produce two active holders (ROLE-052). */
    @Test
    void concurrentIcClaimsNeverProduceTwoHolders() throws Exception {
        UserId[] claimants = {f.w.bob, f.w.carol, f.w.dan, f.w.bob, f.w.carol, f.w.dan};
        ExecutorService pool = Executors.newFixedThreadPool(claimants.length);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (UserId u : claimants) {
            fs.add(pool.submit(() -> {
                go.await();
                try {
                    f.assignments.assign(f.w.inc1, ic.id(), u, null);
                } catch (ConflictException e) {
                    // acceptable: the second claimant lost the race
                }
                return null;
            }));
        }
        go.countDown();
        for (Future<?> x : fs) {
            x.get();
        }
        pool.shutdown();
        List<RoleAssignmentView> history = f.assignments.history(f.w.inc1);
        assertThat(history).filteredOn(h -> h.endedAt() == null).hasSize(1);
        assertThat(history).filteredOn(h -> h.endedAt() != null).allSatisfy(h -> assertThat(h.endedReason()).isEqualTo(RoleEndReason.REPLACED));
    }

    /** Review Focus 1: reassign racing unassign serialises (ROLE-053). */
    @Test
    void concurrentReassignAndUnassignSerialize() throws Exception {
        for (int round = 0; round < 10; round++) {
            f.assignments.assign(f.w.inc1, scribe.id(), f.w.bob, null);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<?> a = pool.submit(() -> {
                go.await();
                f.assignments.assign(f.w.inc1, scribe.id(), f.w.carol, null);
                return null;
            });
            Future<?> b = pool.submit(() -> {
                go.await();
                f.assignments.unassign(f.w.inc1, scribe.id());
                return null;
            });
            go.countDown();
            a.get();
            b.get();
            pool.shutdown();
            assertThat(f.assignments.history(f.w.inc1)).filteredOn(h -> h.endedAt() == null && h.roleKey().equals("SCRIBE")).hasSizeLessThanOrEqualTo(1);
            // reset for the next round
            f.assignments.unassign(f.w.inc1, scribe.id());
        }
        assertThat(f.assignments.history(f.w.inc1)).allSatisfy(h -> {
            if (h.endedAt() != null) {
                assertThat(h.endedReason()).isNotNull();
            }
        });
    }
}
