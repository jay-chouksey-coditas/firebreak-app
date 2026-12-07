package com.firebreak.admin.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.events.OrganisationSettingsChanged;
import com.firebreak.admin.api.events.RetentionPolicyChanged;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class OrgApiIT extends ApiIT {

    @org.springframework.beans.factory.annotation.Autowired com.firebreak.admin.api.SubscriptionSync sync;

    private String signUpBody(String email, String password) {
        return "{\"orgName\":\"Acme\",\"name\":\"Ada\",\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    void signUpCreatesAFreeOrgWithTheCreatorAsAdminHoldingOneSeat() throws Exception {
        String email = uniqueEmail("signup");
        JsonNode created = json(call(HttpMethod.POST, "/api/v1/orgs", null, signUpBody(email, PASSWORD)).andExpect(status().isCreated()));
        java.util.UUID orgId = java.util.UUID.fromString(created.path("orgId").asString());

        var login = loginService.login(email, PASSWORD, null, "signup-ip");
        String token = login.sessionToken(); // an Admin without TOTP: enrolment-only session
        assertThat(login.status().name()).isEqualTo("ENROLMENT_REQUIRED");
        UserRecord admin = users.get(new com.firebreak.common.OrgId(orgId), new com.firebreak.common.UserId(java.util.UUID.fromString(created.path("userId").asString())));
        assertThat(admin.role()).isEqualTo(OrgRole.ADMIN);
        var seats = users.seats(admin.orgId());
        assertThat(seats.plan().name()).isEqualTo("FREE");
        assertThat(seats.used()).isEqualTo(1);
        assertThat(token).isNotBlank();
    }

    @Test
    void signUpRejectsBadInputAndATakenEmail() throws Exception {
        UserRecord existing = signUpAdmin();
        call(HttpMethod.POST, "/api/v1/orgs", null, signUpBody(existing.email(), PASSWORD)).andExpect(status().isConflict());
        call(HttpMethod.POST, "/api/v1/orgs", null, signUpBody(uniqueEmail("short"), "short")).andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/orgs", null, signUpBody("not-an-email", PASSWORD)).andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/orgs", null, "{\"orgName\":\" \",\"name\":\"A\",\"email\":\"" + uniqueEmail("x") + "\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/orgs", null, "{\"orgName\":\"A\",\"name\":\"A\",\"email\":\"" + uniqueEmail("y") + "\",\"password\":\"" + PASSWORD + "\",\"plan\":\"PAID\"}")
                .andExpect(status().isBadRequest());
    }

    @Test
    void anyMemberReadsTheOrgAndWorkingDaysAreMonToFri() throws Exception {
        UserRecord admin = signUpAdmin();
        for (OrgRole role : OrgRole.values()) {
            String token = sessionOf(role == OrgRole.ADMIN ? admin : activeUser(admin, role));
            call(HttpMethod.GET, "/api/v1/org", token, null).andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(admin.orgId().value().toString()))
                    .andExpect(jsonPath("$.plan").value("FREE"))
                    .andExpect(jsonPath("$.workingDays[0]").value("MONDAY"))
                    .andExpect(jsonPath("$.workingDays[4]").value("FRIDAY"));
        }
    }

    @Test
    void anAdminPatchesNameAndTimezoneAndOthersCannot() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        events.clear();
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"name\":\"Renamed é\",\"timezone\":\"Asia/Kolkata\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Renamed é"))
                .andExpect(jsonPath("$.timezone").value("Asia/Kolkata"));
        assertThat(events.of(OrganisationSettingsChanged.class)).hasSize(1);

        events.clear();
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"name\":\"Renamed é\"}").andExpect(status().isOk());
        assertThat(events.of(OrganisationSettingsChanged.class)).isEmpty(); // nothing changed, nothing published

        for (OrgRole role : new OrgRole[] {OrgRole.RESPONDER, OrgRole.VIEWER}) {
            call(HttpMethod.PATCH, "/api/v1/org", sessionOf(activeUser(admin, role)), "{\"name\":\"Hack\"}").andExpect(status().isForbidden());
        }
    }

    @Test
    void patchRefusesWorkingDaysPlanSeatsAndBadValues() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"workingDays\":[\"SATURDAY\"]}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"plan\":\"PAID\"}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"purchasedSeats\":50}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"name\":\"  \"}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"timezone\":\"Mars/Base\"}").andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/api/v1/org", token, null).andExpect(jsonPath("$.plan").value("FREE"));
    }

    @Test
    void entitlementsFollowThePlan() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(activeUser(admin, OrgRole.VIEWER));
        JsonNode free = json(call(HttpMethod.GET, "/api/v1/org/entitlements", token, null).andExpect(status().isOk()));
        assertThat(free.path("plan").asString()).isEqualTo("FREE");
        free.path("features").forEach(v -> assertThat(v.asBoolean()).isFalse());
        assertThat(free.path("maxStatusPages").asInt()).isEqualTo(1);

        sync.applySubscription(admin.orgId(), com.firebreak.admin.api.Plan.PAID, 5, "sub_t", clock.instant());
        JsonNode paid = json(call(HttpMethod.GET, "/api/v1/org/entitlements", token, null));
        assertThat(paid.path("plan").asString()).isEqualTo("PAID");
        paid.path("features").forEach(v -> assertThat(v.asBoolean()).isTrue());
    }

    @Test
    void retentionDefaultsAndRulesOverHttp() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        call(HttpMethod.GET, "/api/v1/org/retention", token, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.incidentDataRetentionDays").value((Object) null)).andExpect(jsonPath("$.auditRetentionDays").value(365));

        call(HttpMethod.PUT, "/api/v1/org/retention", token, "{\"auditRetentionDays\":364}").andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/api/v1/org/retention", token, "{\"incidentDataRetentionDays\":30}").andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/api/v1/org/retention", token, "{\"auditRetentionDays\":400}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PLAN_REQUIRED"));

        events.clear();
        call(HttpMethod.PUT, "/api/v1/org/retention", token, "{\"incidentDataRetentionDays\":90,\"auditRetentionDays\":365}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.incidentDataRetentionDays").value(90));
        assertThat(events.of(RetentionPolicyChanged.class)).hasSize(1);

        sync.applySubscription(admin.orgId(), com.firebreak.admin.api.Plan.PAID, 5, "sub_t", clock.instant());
        call(HttpMethod.PUT, "/api/v1/org/retention", token, "{\"auditRetentionDays\":730}").andExpect(status().isOk())
                .andExpect(jsonPath("$.incidentDataRetentionDays").value((Object) null)).andExpect(jsonPath("$.auditRetentionDays").value(730));

        call(HttpMethod.GET, "/api/v1/org/retention", sessionOf(activeUser(admin, OrgRole.RESPONDER)), null).andExpect(status().isForbidden());
    }

    @Test
    void anotherOrganisationsAdminSeesOnlyTheirOwnOrg() throws Exception {
        UserRecord a = signUpAdmin();
        UserRecord b = signUpAdmin();
        call(HttpMethod.GET, "/api/v1/org", sessionOf(a), null).andExpect(jsonPath("$.id").value(a.orgId().value().toString()));
        call(HttpMethod.GET, "/api/v1/org", sessionOf(b), null).andExpect(jsonPath("$.id").value(b.orgId().value().toString()));
    }
}
