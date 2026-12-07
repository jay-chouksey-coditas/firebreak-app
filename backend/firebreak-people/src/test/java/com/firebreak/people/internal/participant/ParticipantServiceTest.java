package com.firebreak.people.internal.participant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.firebreak.common.Actor;
import com.firebreak.common.ConflictException;
import com.firebreak.common.UserId;
import com.firebreak.common.ValidationException;
import com.firebreak.people.api.JoinSource;
import com.firebreak.people.api.LeaveReason;
import com.firebreak.people.api.ParticipantView;
import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.events.ParticipantLeft;
import com.firebreak.people.testsupport.PeopleFixture;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** TC-PPL-PART-001..008, 021, 030..033, 036; SEAT-004/005/033; EVT-005/006. */
class ParticipantServiceTest {

    PeopleFixture f;

    @BeforeEach
    void setUp() {
        f = new PeopleFixture();
        f.w.as(f.w.bob);
    }

    @Test
    void joinOpensSessionAndPublishes() {
        ParticipantView v = f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        assertThat(v.userId()).isEqualTo(f.w.bob);
        assertThat(v.sessions()).singleElement().satisfies(s -> {
            assertThat(s.joinedAt()).isEqualTo(PeopleFixture.T0);
            assertThat(s.leftAt()).isNull();
            assertThat(s.joinSource()).isEqualTo(JoinSource.SELF);
        });
        assertThat(f.events.of(ParticipantJoined.class)).singleElement().satisfies(e -> {
            assertThat(e.joinSource()).isEqualTo(JoinSource.SELF);
            assertThat(e.seatless()).isFalse();
            assertThat(e.userId()).isEqualTo(f.w.bob);
            assertThat(e.incidentId()).isEqualTo(f.w.inc1);
            assertThat(e.orgId()).isEqualTo(f.w.orgA);
            assertThat(e.actor()).isEqualTo(new Actor.UserActor(f.w.bob));
            assertThat(e.eventId()).isNotNull();
        });
    }

    @Test
    void leaveClosesSessionWithActiveDuration() {
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        f.clock.advance(Duration.ofMinutes(42));
        f.participants.leave(f.w.inc1, f.w.bob);
        ParticipantView v = f.participants.list(f.w.inc1).get(0);
        assertThat(v.sessions()).singleElement().satisfies(s -> {
            assertThat(s.leftAt()).isEqualTo(PeopleFixture.T0.plus(Duration.ofMinutes(42)));
            assertThat(s.leaveReason()).isEqualTo(LeaveReason.LEFT);
        });
        assertThat(f.events.of(ParticipantLeft.class)).singleElement().satisfies(e -> {
            assertThat(e.activeDuration()).isEqualTo(Duration.ofMinutes(42));
            assertThat(e.leaveReason()).isEqualTo(LeaveReason.LEFT);
        });
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.bob)).isFalse();
    }

    @Test
    void rejoinOpensSecondSessionAndDerivedValuesUseTheClock() {
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        f.clock.advance(Duration.ofHours(1));
        f.participants.leave(f.w.inc1, f.w.bob);
        f.clock.advance(Duration.ofHours(1));
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.CHAT_CHANNEL);
        f.clock.advance(Duration.ofMinutes(30));
        ParticipantView v = f.participants.list(f.w.inc1).get(0);
        assertThat(v.sessions()).hasSize(2);
        assertThat(v.firstJoinedAt()).isEqualTo(PeopleFixture.T0);
        assertThat(v.lastLeftAt()).isEqualTo(PeopleFixture.T0.plus(Duration.ofHours(1)));
        assertThat(v.activeFor()).isEqualTo(Duration.ofMinutes(30));
        // the participant keeps the first join source; the second session records its own
        assertThat(v.joinSource()).isEqualTo(JoinSource.SELF);
        assertThat(v.sessions().get(1).joinSource()).isEqualTo(JoinSource.CHAT_CHANNEL);
        assertThat(f.events.of(ParticipantJoined.class)).hasSize(2);
    }

    @Test
    void isActiveParticipantTracksSessions() {
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.bob)).isFalse();
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.bob)).isTrue();
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.carol)).isFalse();
        f.participants.leave(f.w.inc1, f.w.bob);
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.bob)).isFalse();
    }

    @Test
    void slackJoinAndLeaveUseChatChannel() {
        f.w.ctx.actor = new Actor.IntegrationActor("slack");
        f.participants.join(f.w.inc1, f.w.carol, JoinSource.CHAT_CHANNEL);
        assertThat(f.participants.list(f.w.inc1).get(0).sessions().get(0).joinSource()).isEqualTo(JoinSource.CHAT_CHANNEL);
        assertThat(f.events.of(ParticipantJoined.class).get(0).actor()).isEqualTo(new Actor.IntegrationActor("slack"));
    }

    @Test
    void doubleJoinKeepsOneOpenSessionAndTheOriginalSource() {
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.DECLARER);
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        ParticipantView v = f.participants.list(f.w.inc1).get(0);
        assertThat(v.sessions()).hasSize(1);
        assertThat(v.joinSource()).isEqualTo(JoinSource.DECLARER);
        assertThat(f.events.of(ParticipantJoined.class)).hasSize(1);
    }

    @Test
    void concurrentJoinsLeaveOneSession() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            fs.add(pool.submit(() -> {
                go.await();
                f.participants.join(f.w.orgA, f.w.inc1, f.w.carol, JoinSource.SELF, new Actor.UserActor(f.w.carol));
                return null;
            }));
        }
        go.countDown();
        for (Future<?> x : fs) {
            x.get();
        }
        pool.shutdown();
        assertThat(f.participants.list(f.w.inc1)).hasSize(1);
        assertThat(f.participants.list(f.w.inc1).get(0).sessions()).hasSize(1);
        assertThat(f.events.of(ParticipantJoined.class)).hasSize(1);
    }

    @Test
    void leaveWhenNotParticipantIsNoOp() {
        f.participants.leave(f.w.inc1, f.w.dan);
        assertThat(f.events.all()).isEmpty();
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        f.participants.leave(f.w.inc1, f.w.bob);
        f.events.clear();
        f.participants.leave(f.w.inc1, f.w.bob);
        assertThat(f.events.all()).isEmpty();
    }

    @Test
    void seatlessOnlyViaPageAckWithoutASeat() {
        f.participants.join(f.w.orgA, f.w.inc1, f.w.vera, JoinSource.PAGE_ACK, Actor_system());
        f.participants.join(f.w.orgA, f.w.inc1, f.w.bob, JoinSource.PAGE_ACK, Actor_system());
        f.participants.join(f.w.orgA, f.w.inc1, f.w.alice, JoinSource.SELF, Actor_system());
        UserId vera = f.w.vera;
        assertThat(f.participants.list(f.w.inc1)).extracting(ParticipantView::userId, ParticipantView::seatless)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(vera, true), org.assertj.core.groups.Tuple.tuple(f.w.bob, false),
                        org.assertj.core.groups.Tuple.tuple(f.w.alice, false));
        assertThat(f.events.of(ParticipantJoined.class)).filteredOn(e -> e.userId().equals(vera)).singleElement()
                .satisfies(e -> assertThat(e.seatless()).isTrue());
        // a Viewer who joins by themselves is not seatless
        f.participants.join(f.w.orgA, f.w.incRes, f.w.vera, JoinSource.SELF, Actor_system());
        assertThat(f.participants.list(f.w.incRes).get(0).seatless()).isFalse();
    }

    private static Actor Actor_system() {
        return new Actor.SystemActor("test");
    }

    @Test
    void joinOnEndedIncidentIsConflict() {
        assertThatThrownBy(() -> f.participants.join(f.w.incRes, f.w.bob, JoinSource.SELF)).isInstanceOf(ConflictException.class);
        assertThat(f.participants.list(f.w.incRes)).isEmpty();
    }

    @Test
    void unknownOrOtherOrgUserIsRejected() {
        assertThatThrownBy(() -> f.participants.join(f.w.inc1, f.w.zoe, JoinSource.SELF)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> f.participants.join(f.w.inc1, new UserId(UUID.randomUUID()), JoinSource.SELF))
                .isInstanceOf(ValidationException.class);
        assertThat(f.participants.list(f.w.inc1)).isEmpty();
    }

    @Test
    void endAllSessionsClosesOpenSessionsWithIncidentEnded() {
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        f.participants.join(f.w.orgA, f.w.inc1, f.w.carol, JoinSource.ROLE, Actor_system());
        f.participants.leave(f.w.inc1, f.w.bob);
        f.clock.advance(Duration.ofHours(2));
        f.events.clear();
        int closed = f.participants.endAllSessions(f.w.orgA, f.w.inc1, LeaveReason.INCIDENT_ENDED, Actor_system());
        assertThat(closed).isEqualTo(1);
        assertThat(f.events.of(ParticipantLeft.class)).singleElement().satisfies(e -> {
            assertThat(e.userId()).isEqualTo(f.w.carol);
            assertThat(e.leaveReason()).isEqualTo(LeaveReason.INCIDENT_ENDED);
            assertThat(e.activeDuration()).isEqualTo(Duration.ofHours(2));
        });
        assertThat(f.participants.isActiveParticipant(f.w.inc1, f.w.carol)).isFalse();
    }

    @Test
    void listIsPerIncident() {
        f.participants.join(f.w.inc1, f.w.bob, JoinSource.SELF);
        assertThat(f.participants.list(f.w.inc1)).hasSize(1);
        assertThat(f.participants.list(f.w.incR)).isEmpty();
    }
}
