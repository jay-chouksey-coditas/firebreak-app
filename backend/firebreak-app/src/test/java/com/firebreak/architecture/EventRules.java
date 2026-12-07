package com.firebreak.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.firebreak.common.DomainEvent;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.IncidentId;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;
import java.util.Set;

/** Event conventions (specs 3.3): where events live, what they are, and which ones hide from the timeline. */
final class EventRules {

    /** The only incident-scoped events that are not {@code IncidentEvent} (decision K3). */
    static final Set<String> INCIDENT_EVENT_EXCEPTIONS = Set.of("SeatlessParticipationRecorded");

    /** The only events that override {@code timelineVisible()} (decisions G2, E5). */
    static final Set<String> TIMELINE_HIDDEN = Set.of("PirSectionEdited", "PirCommentAdded", "PirStatusChanged",
            "ContributingFactorsChanged", "UpdateReminderSent");

    private EventRules() {}

    private static String eventsPackage(String root) {
        return root + ".*.api.events..";
    }

    static ArchRule everythingInApiEventsIsAnEvent(String root) {
        return classes().that().resideInAPackage(eventsPackage(root))
                .and().haveNameNotMatching(".*package-info")
                .should().beAssignableTo(DomainEvent.class)
                .because("api.events holds domain events only (AC4)")
                .allowEmptyShould(true);
    }

    static ArchRule eventsAreRecords(String root) {
        return classes().that().implement(DomainEvent.class).and().areNotInterfaces()
                .and().resideOutsideOfPackage(ArchSupport.commonPackage(root) + "..")
                .should().beRecords()
                .allowEmptyShould(true);
    }

    static ArchRule eventsLiveInApiEvents(String root) {
        return classes().that().implement(DomainEvent.class).and().areNotInterfaces()
                .and().resideOutsideOfPackage(ArchSupport.commonPackage(root) + "..")
                .should().resideInAPackage(eventsPackage(root))
                .allowEmptyShould(true);
    }

    /** A record with a direct {@link IncidentId} component is incident-scoped and must be an {@link IncidentEvent}. */
    static ArchRule incidentScopedEventsAreIncidentEvents(String root) {
        return classes().that().implement(DomainEvent.class).and().areNotInterfaces()
                .and().resideOutsideOfPackage(ArchSupport.commonPackage(root) + "..")
                .should(new ArchCondition<JavaClass>("implement IncidentEvent when they carry an IncidentId") {
                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        boolean scoped = c.getFields().stream()
                                .anyMatch(f -> f.getRawType().isEquivalentTo(IncidentId.class));
                        if (scoped && !c.isAssignableTo(IncidentEvent.class)
                                && !INCIDENT_EVENT_EXCEPTIONS.contains(c.getSimpleName())) {
                            events.add(SimpleConditionEvent.violated(c,
                                    c.getName() + " has an IncidentId but does not implement IncidentEvent"));
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    /** Events carry ids and changed values, never aggregates from {@code internal} or JPA entities. */
    static ArchRule eventsCarryNoAggregates(String root) {
        return classes().that().implement(DomainEvent.class).and().areNotInterfaces()
                .should(new ArchCondition<JavaClass>("not hold internal types or entities") {
                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        for (JavaField f : c.getFields()) {
                            JavaClass t = f.getRawType();
                            boolean internal = t.getPackageName().contains(".internal");
                            boolean entity = t.getAnnotations().stream()
                                    .anyMatch(a -> a.getRawType().getName().equals("jakarta.persistence.Entity"));
                            if (internal || entity) {
                                events.add(SimpleConditionEvent.violated(c,
                                        c.getName() + "." + f.getName() + " holds an aggregate (" + t.getName() + ")"));
                            }
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    /** Listeners of domain events use {@code @ApplicationModuleListener}, not plain Spring listeners (specs 3.3). */
    static ArchRule listenersUseApplicationModuleListener(String root) {
        return classes().should(new ArchCondition<JavaClass>("use @ApplicationModuleListener for domain events") {
            @Override
            public void check(JavaClass c, ConditionEvents events) {
                // The stream relay is the one deliberate exception: it must run synchronously right after commit (and
                // also when there is no transaction) so that push latency stays small and no event is lost to an async
                // hand-off. It only forwards ids to the PushBroker and does no business work (app tasks.md, APP-T08).
                if (c.getName().equals("com.firebreak.app.stream.ClientVisibleEventRelay")) {
                    return;
                }
                for (JavaMethod m : c.getMethods()) {
                    boolean plainListener = m.isAnnotatedWith("org.springframework.context.event.EventListener")
                            || m.isAnnotatedWith("org.springframework.transaction.event.TransactionalEventListener");
                    boolean takesEvent = m.getRawParameterTypes().stream().anyMatch(p -> p.isAssignableTo(DomainEvent.class));
                    if (plainListener && takesEvent) {
                        events.add(SimpleConditionEvent.violated(m, m.getFullName() + " is a plain listener of a DomainEvent"));
                    }
                }
            }
        }).allowEmptyShould(true);
    }

    static ArchRule noDeletionEvents(String root) {
        return noClasses().should().haveSimpleName("OrganisationDeleted").orShould().haveSimpleName("IncidentDeleted")
                .allowEmptyShould(true);
    }

    /** Only the listed events may declare {@code timelineVisible()}; all others inherit the default (AC5). */
    static ArchRule onlyListedEventsOverrideTimelineVisible(String root) {
        return classes().that().implement(IncidentEvent.class).and().areNotInterfaces()
                .should(new ArchCondition<JavaClass>("not declare timelineVisible() unless listed") {
                    @Override
                    public void check(JavaClass c, ConditionEvents events) {
                        boolean declares = c.getMethods().stream().anyMatch(m -> m.getName().equals("timelineVisible"));
                        if (declares && !TIMELINE_HIDDEN.contains(c.getSimpleName())) {
                            events.add(SimpleConditionEvent.violated(c,
                                    c.getName() + " overrides timelineVisible() but is not in the hidden list"));
                        }
                    }
                })
                .allowEmptyShould(true);
    }

    /** K3: the seatless-participation event is a billing fact and must never become an IncidentEvent. */
    static ArchRule seatlessParticipationIsNotAnIncidentEvent(String root) {
        return noClasses().that().haveSimpleName("SeatlessParticipationRecorded")
                .should().implement(IncidentEvent.class)
                .allowEmptyShould(true);
    }

    static List<ArchRule> all(String root) {
        return List.of(everythingInApiEventsIsAnEvent(root), eventsAreRecords(root), eventsLiveInApiEvents(root),
                incidentScopedEventsAreIncidentEvents(root), eventsCarryNoAggregates(root),
                listenersUseApplicationModuleListener(root), noDeletionEvents(root),
                onlyListedEventsOverrideTimelineVisible(root), seatlessParticipationIsNotAnIncidentEvent(root));
    }
}
