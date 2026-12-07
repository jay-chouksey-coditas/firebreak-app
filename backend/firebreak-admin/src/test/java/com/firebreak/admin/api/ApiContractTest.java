package com.firebreak.admin.api;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.firebreak.admin.api.events.PlanChanged;
import com.firebreak.admin.api.events.PushedToClients;
import com.firebreak.admin.api.events.SeatlessParticipationRecorded;
import com.firebreak.common.DomainEvent;
import com.firebreak.common.IncidentEvent;
import com.firebreak.common.OrgId;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ApiContractTest {

    private static final JavaClasses ADMIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.firebreak.admin");

    private static Set<JavaClass> events() {
        return ADMIN.stream()
                .filter(c -> c.getPackageName().equals("com.firebreak.admin.api.events"))
                .filter(c -> !c.getSimpleName().equals("package-info"))
                .collect(Collectors.toSet());
    }

    @Test
    void capabilityEnumHasSixteenValuesNamedAsTheMatrix() {
        assertThat(Arrays.stream(Capability.values()).map(Enum::name)).containsExactlyInAnyOrder(
                "VIEW_INCIDENTS", "SUBSCRIBE", "DECLARE_INCIDENT", "ACT_IN_INCIDENT", "EDIT_PIR", "VIEW_REPORTS",
                "MANAGE_CATALOG", "EDIT_OWNED_SERVICE_LINKS", "CONFIGURE_ORG", "MANAGE_USERS_TEAMS", "MANAGE_SEATS_PLAN",
                "MANAGE_API_KEYS", "MANAGE_INTEGRATIONS", "MANAGE_SSO_SCIM", "VIEW_AUDIT_LOG", "EDIT_OWN_PROFILE");
    }

    @Test
    void otherEnumsMatchTheSpec() {
        assertThat(OrgRole.values()).containsExactly(OrgRole.ADMIN, OrgRole.RESPONDER, OrgRole.VIEWER);
        assertThat(Plan.values()).containsExactly(Plan.FREE, Plan.PAID);
        assertThat(GrantResult.values()).containsExactly(GrantResult.GRANTED, GrantResult.ALREADY_GRANTED, GrantResult.NOT_NEEDED);
        assertThat(Arrays.stream(Feature.values()).map(Enum::name)).containsExactlyInAnyOrder("SSO_SCIM",
                "STATUS_PAGE_CUSTOM_DOMAIN", "STATUS_PAGE_BRANDING", "EXTERNAL_MESSAGE_APPROVALS",
                "REPORTING_DASHBOARDS", "EXTENDED_AUDIT_RETENTION");
        assertThat(ContactMethodType.values()).hasSize(4);
    }

    @Test
    void noAdminEventIsAnIncidentEvent() {
        assertThat(events()).isNotEmpty();
        for (JavaClass c : events()) {
            assertThat(c.isAssignableTo(DomainEvent.class)).as(c.getName()).isTrue();
            assertThat(c.isAssignableTo(IncidentEvent.class)).as(c.getName()).isFalse();
        }
    }

    @Test
    void seatlessParticipationCarriesAnIncidentIdButIsAPlainDomainEvent() {
        assertThat(SeatlessParticipationRecorded.class.getRecordComponents())
                .anyMatch(c -> c.getName().equals("incidentId"));
        assertThat(DomainEvent.class.isAssignableFrom(SeatlessParticipationRecorded.class)).isTrue();
        assertThat(IncidentEvent.class.isAssignableFrom(SeatlessParticipationRecorded.class)).isFalse();
    }

    @Test
    void noOrganisationDeletedEventExists() {
        assertThat(events()).noneMatch(c -> c.getSimpleName().equals("OrganisationDeleted"));
    }

    @Test
    void everyEventIsARecordWithEventIdAndOrgId() {
        for (JavaClass c : events()) {
            if (c.isInterface()) {
                continue;
            }
            assertThat(c.isRecord()).as(c.getName()).isTrue();
            assertThat(c.getFields().stream().map(f -> f.getName())).contains("eventId", "orgId", "occurredAt");
        }
    }

    @Test
    void generatedEventIdsAreUniqueAndOrgIsSet() {
        Set<UUID> ids = new HashSet<>();
        OrgId org = new OrgId(UUID.randomUUID());
        for (int i = 0; i < 1000; i++) {
            var e = new PlanChanged(UUID.randomUUID(), org, Instant.EPOCH, Plan.FREE, Plan.PAID, 3);
            ids.add(e.eventId());
            assertThat(e.orgId()).isEqualTo(org);
        }
        assertThat(ids).hasSize(1000);
    }

    @Test
    void onlyTheSixDocumentedEventsArePushedToClients() {
        Set<String> pushed = events().stream()
                .filter(c -> !c.isInterface() && c.isAssignableTo(PushedToClients.class))
                .map(JavaClass::getSimpleName)
                .collect(Collectors.toSet());
        assertThat(pushed).containsExactlyInAnyOrder("PlanChanged", "UserDeactivated", "UserReactivated",
                "OrgRoleChanged", "SeatThresholdReached", "SeatlessParticipationRecorded");
    }

    @Test
    void apiTypesDoNotExposeInternalPackages() {
        noClasses().that().resideInAPackage("com.firebreak.admin.api..")
                .should().dependOnClassesThat().resideInAPackage("com.firebreak.admin.internal..")
                .check(ADMIN);
    }

    @Test
    void everyApiInterfaceIsPresent() {
        classes().that().haveSimpleName("AccessPolicy").or().haveSimpleName("Entitlements")
                .or().haveSimpleName("Directory").or().haveSimpleName("PagedParticipation")
                .or().haveSimpleName("OrgSettingsQuery").or().haveSimpleName("SubscriptionSync")
                .or().haveSimpleName("ApiKeyAuthenticator")
                .and().resideInAPackage("com.firebreak.admin.api")
                .should().beInterfaces()
                .check(ADMIN);
        assertThat(ADMIN.stream().filter(c -> c.getPackageName().equals("com.firebreak.admin.api.spi"))
                .map(JavaClass::getSimpleName)).contains("AdminNotifier", "AuthEmailSender", "BillingProvider",
                "AuditVisibilityFilter", "AdminNotice", "AuditEntryRef");
    }

    @Test
    void recordsCopyTheirCollections() {
        var src = new java.util.ArrayList<com.firebreak.common.UserId>();
        var team = new TeamSummary(new com.firebreak.common.TeamId(UUID.randomUUID()), "t", src, src, src, null, false);
        src.add(new com.firebreak.common.UserId(UUID.randomUUID()));
        assertThat(team.memberIds()).isEmpty();
    }

    @Test
    void retentionPolicyEnforcesTheAuditMinimum() {
        assertThat(RetentionPolicy.defaults().incidentDataKeptIndefinitely()).isTrue();
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new RetentionPolicy(null, 364));
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> new RetentionPolicy(0, 365));
    }
}
