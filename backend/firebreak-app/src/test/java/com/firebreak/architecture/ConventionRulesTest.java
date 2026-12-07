package com.firebreak.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

/** Event conventions (AC4, AC5, K3) and the Clock convention. */
class ConventionRulesTest {

    private static final JavaClasses MAIN = ArchSupport.mainClasses();
    private static final String EVENTS_ROOT = ArchSupport.FIXTURES + ".events";
    private static final JavaClasses EVENT_FIXTURES = ArchSupport.fixtures("events");

    private static void failsOn(ArchRule rule, JavaClasses classes, String offender) {
        assertThatThrownBy(() -> rule.check(classes)).isInstanceOf(AssertionError.class).hasMessageContaining(offender);
    }

    @Test
    void realCodeFollowsEventRules() {
        for (ArchRule rule : EventRules.all(ArchSupport.ROOT)) {
            rule.check(MAIN);
        }
    }

    @Test
    void realCodeNeverReadsTheWallClockOutsideClockConfig() {
        ClockRules.noWallClockShortcuts(ArchSupport.ROOT).check(MAIN);
    }

    @Test
    void exceptionListsAreExactlyTheDecidedOnes() {
        assertThat(EventRules.INCIDENT_EVENT_EXCEPTIONS).containsExactly("SeatlessParticipationRecorded");
        assertThat(EventRules.TIMELINE_HIDDEN).containsExactlyInAnyOrder("PirSectionEdited", "PirCommentAdded",
                "PirStatusChanged", "ContributingFactorsChanged", "UpdateReminderSent");
    }

    @Test
    void nonRecordEventFails() {
        failsOn(EventRules.eventsAreRecords(EVENTS_ROOT), EVENT_FIXTURES, "FooHappened");
    }

    @Test
    void misplacedEventFails() {
        failsOn(EventRules.eventsLiveInApiEvents(EVENTS_ROOT), EVENT_FIXTURES, "MisplacedEvent");
    }

    @Test
    void incidentScopedEventWithoutIncidentEventFails() {
        failsOn(EventRules.incidentScopedEventsAreIncidentEvents(EVENTS_ROOT), EVENT_FIXTURES, "MissingIncidentEvent");
    }

    @Test
    void nonEventInApiEventsFails() {
        failsOn(EventRules.everythingInApiEventsIsAnEvent(EVENTS_ROOT), EVENT_FIXTURES, "PlainDto");
    }

    @Test
    void aggregateInsideEventFails() {
        failsOn(EventRules.eventsCarryNoAggregates(EVENTS_ROOT), EVENT_FIXTURES, "AggregateEvent");
    }

    @Test
    void unlistedTimelineVisibleOverrideFailsEvenWhenItReturnsTrue() {
        failsOn(EventRules.onlyListedEventsOverrideTimelineVisible(EVENTS_ROOT), EVENT_FIXTURES, "FooOverrides");
    }

    @Test
    void seatlessParticipationBecomingAnIncidentEventIsCaught() {
        failsOn(EventRules.seatlessParticipationIsNotAnIncidentEvent(EVENTS_ROOT), EVENT_FIXTURES,
                "SeatlessParticipationRecorded");
    }

    @Test
    void instantNowFailsAndNamesTheClass() {
        failsOn(ClockRules.noWallClockShortcuts(ArchSupport.FIXTURES + ".clock"), ArchSupport.fixtures("clock"),
                "UsesInstantNow");
    }
}
