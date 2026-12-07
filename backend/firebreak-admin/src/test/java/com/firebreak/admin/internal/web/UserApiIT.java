package com.firebreak.admin.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.api.Plan;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.internal.user.TeamService;
import com.firebreak.admin.support.ApiIT;
import com.firebreak.common.Actor;
import com.firebreak.common.UserId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class UserApiIT extends ApiIT {

    @Autowired TeamService teams;

    private String invite(String token, String email, OrgRole role, boolean ack) throws Exception {
        return "{\"name\":\"Pat\",\"email\":\"" + email + "\",\"orgRole\":\"" + role + "\""
                + (ack ? ",\"acknowledgeSeatWarning\":true" : "") + "}";
    }

    @Test
    void inviteCreatesAnInvitedUserAndSendsTheLink() throws Exception {
        UserRecord admin = signUpAdmin();
        String email = uniqueEmail("pat");
        call(HttpMethod.POST, "/api/v1/users", sessionOf(admin), invite(null, email, OrgRole.RESPONDER, false))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("INVITED"))
                .andExpect(jsonPath("$.orgRole").value("RESPONDER")).andExpect(jsonPath("$.email").value(email));
        assertThat(emails.sent).hasSize(1);
        assertThat(emails.sent.get(0).link().toString()).startsWith("https://app.test/accept-invite?token=");
    }

    @Test
    void theFreeLimitAnswers409WithItsCodeAndNothingChanges() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        for (int i = 0; i < 4; i++) {
            call(HttpMethod.POST, "/api/v1/users", token, invite(null, uniqueEmail("r"), OrgRole.RESPONDER, false)).andExpect(status().isCreated());
        }
        call(HttpMethod.POST, "/api/v1/users", token, invite(null, uniqueEmail("over"), OrgRole.RESPONDER, true))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SEAT_LIMIT_FREE"));
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(5);
        // Viewers are free and unlimited
        call(HttpMethod.POST, "/api/v1/users", token, invite(null, uniqueEmail("v"), OrgRole.VIEWER, false)).andExpect(status().isCreated());
    }

    @Test
    void paidOverrunNeedsAcknowledgementThenAsksBillingForOneMoreSeat() throws Exception {
        UserRecord admin = signUpAdmin();
        jdbc.sql("update organisation set plan = ?, purchased_seats = 1 where id = ?").params(Plan.PAID.name(), admin.orgId().value()).update();
        String token = sessionOf(admin);
        String email = uniqueEmail("extra");
        call(HttpMethod.POST, "/api/v1/users", token, invite(null, email, OrgRole.RESPONDER, false))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SEAT_WARNING_PURCHASED"));
        call(HttpMethod.POST, "/api/v1/users", token, invite(null, email, OrgRole.RESPONDER, true)).andExpect(status().isCreated());
        assertThat(billing.seatRequests).extracting(r -> r.seats()).containsExactly(2);
    }

    @Test
    void listPagesFiltersAndRejectsBadParameters() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        for (int i = 0; i < 4; i++) {
            activeUser(admin, OrgRole.VIEWER);
        }
        JsonNode first = json(call(HttpMethod.GET, "/api/v1/users?size=2", token, null).andExpect(status().isOk()));
        assertThat(first.path("items")).hasSize(2);
        String cursor = first.path("nextCursor").asString();
        assertThat(cursor).isNotBlank();
        JsonNode second = json(call(HttpMethod.GET, "/api/v1/users?size=2&cursor=" + cursor, token, null));
        assertThat(second.path("items").get(0).path("id").asString()).isNotEqualTo(first.path("items").get(0).path("id").asString());

        assertThat(json(call(HttpMethod.GET, "/api/v1/users?role=ADMIN", token, null)).path("items")).hasSize(1);
        assertThat(json(call(HttpMethod.GET, "/api/v1/users?status=INVITED", token, null)).path("items")).isEmpty();
        call(HttpMethod.GET, "/api/v1/users?role=BOSS", token, null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/api/v1/users?cursor=tampered", token, null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/api/v1/users?size=0", token, null).andExpect(status().isBadRequest());
    }

    @Test
    void listFiltersByTeamAndEverySearchIsLimitedToTheOrganisation() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        UserRecord member = activeUser(admin, OrgRole.RESPONDER);
        activeUser(admin, OrgRole.VIEWER);
        var team = teams.create(admin.orgId(), new Actor.UserActor(admin.id()), "Ops", null, null);
        teams.setMembers(admin.orgId(), new Actor.UserActor(admin.id()), team.id(), List.of(member.id()));
        String token = sessionOf(admin);

        JsonNode byTeam = json(call(HttpMethod.GET, "/api/v1/users?teamId=" + team.id().value(), token, null));
        assertThat(byTeam.path("items")).hasSize(1);
        assertThat(byTeam.path("items").get(0).path("id").asString()).isEqualTo(member.id().value().toString());
        assertThat(json(call(HttpMethod.GET, "/api/v1/users?query=" + other.email().substring(0, 12), token, null)).path("items")).isEmpty();
    }

    @Test
    void anyMemberReadsAUserButOtherOrganisationsAre404() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        call(HttpMethod.GET, "/api/v1/users/" + admin.id().value(), sessionOf(viewer), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(admin.id().value().toString()));
        call(HttpMethod.GET, "/api/v1/users/" + other.id().value(), sessionOf(viewer), null).andExpect(status().isNotFound());
        call(HttpMethod.GET, "/api/v1/users/" + UUID.randomUUID(), sessionOf(viewer), null).andExpect(status().isNotFound());
    }

    @Test
    void patchEditsProfileFieldsAndValidatesThem() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        String token = sessionOf(admin);
        String path = "/api/v1/users/" + u.id().value();

        call(HttpMethod.PATCH, path, token, "{\"name\":\"New Name\",\"contactMethods\":[{\"type\":\"PHONE_SMS\",\"value\":\"+14155550123\",\"primary\":true}],"
                + "\"externalIds\":{\"SLACK\":\"U123\"}}").andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New Name")).andExpect(jsonPath("$.contactMethods[0].value").value("+14155550123"))
                .andExpect(jsonPath("$.externalIds.SLACK").value("U123"));

        call(HttpMethod.PATCH, path, token, "{\"contactMethods\":[{\"type\":\"PUSH\",\"value\":\"x\"}]}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, path, token, "{\"contactMethods\":[{\"type\":\"PHONE_SMS\",\"value\":\"(415) 555-0123\"}]}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, path, token, "{\"name\":\"\"}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, path, token, "{\"orgRole\":\"ADMIN\"}").andExpect(status().isBadRequest());
        call(HttpMethod.PATCH, path, token, "{\"primaryTeamId\":\"" + UUID.randomUUID() + "\"}").andExpect(status().isBadRequest());
        call(HttpMethod.GET, path, token, null).andExpect(jsonPath("$.name").value("New Name"));
    }

    @Test
    void roleChangeAndLastAdminRule() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        String token = sessionOf(admin);

        call(HttpMethod.PUT, "/api/v1/users/" + u.id().value() + "/role", token, "{\"orgRole\":\"RESPONDER\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.orgRole").value("RESPONDER"));
        call(HttpMethod.PUT, "/api/v1/users/" + u.id().value() + "/role", token, "{}").andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/api/v1/users/" + admin.id().value() + "/role", token, "{\"orgRole\":\"VIEWER\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_ADMIN"));
        call(HttpMethod.POST, "/api/v1/users/" + admin.id().value() + "/deactivate", token, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_ADMIN"));
    }

    @Test
    void deactivateAndReactivateReleaseAndRetakeTheSeat() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.RESPONDER);
        String token = sessionOf(admin);
        int used = users.seats(admin.orgId()).used();

        call(HttpMethod.POST, "/api/v1/users/" + u.id().value() + "/deactivate", token, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEACTIVATED"));
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(used - 1);
        call(HttpMethod.POST, "/api/v1/users/" + u.id().value() + "/deactivate", token, null).andExpect(status().isConflict());
        call(HttpMethod.POST, "/api/v1/users/" + u.id().value() + "/reactivate", token, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(used);
    }

    @Test
    void meReturnsTheRoleAndItsCapabilities() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord viewer = activeUser(admin, OrgRole.VIEWER);
        JsonNode me = json(call(HttpMethod.GET, "/api/v1/me", sessionOf(viewer), null).andExpect(status().isOk()));
        assertThat(me.path("orgRole").asString()).isEqualTo("VIEWER");
        List<String> caps = new java.util.ArrayList<>();
        me.path("capabilities").forEach(c -> caps.add(c.asString()));
        assertThat(caps).containsExactlyInAnyOrder("VIEW_INCIDENTS", "SUBSCRIBE", "VIEW_REPORTS", "EDIT_OWN_PROFILE");
        assertThat(me.path("user").path("email").asString()).isEqualTo(viewer.email());
    }

    @Test
    void everyRoleEditsItsOwnNameAndContactsButNotOthers() throws Exception {
        UserRecord admin = signUpAdmin();
        for (OrgRole role : OrgRole.values()) {
            UserRecord u = role == OrgRole.ADMIN ? admin : activeUser(admin, role);
            String token = sessionOf(u);
            call(HttpMethod.PATCH, "/api/v1/me", token, "{\"name\":\"Me " + role + "\",\"contactMethods\":[{\"type\":\"EMAIL\",\"value\":\"me-" + role.name().toLowerCase() + "@acme.io\",\"primary\":true}]}")
                    .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Me " + role));
            call(HttpMethod.PATCH, "/api/v1/me", token, "{\"contactMethods\":[{\"type\":\"PUSH\",\"value\":\"x\"}]}").andExpect(status().isBadRequest());
            call(HttpMethod.PATCH, "/api/v1/me", token, "{\"orgRole\":\"ADMIN\"}").andExpect(status().isBadRequest());
        }
    }

    @Test
    void seatsPageShowsUsageForAdminsOnly() throws Exception {
        UserRecord admin = signUpAdmin();
        activeUser(admin, OrgRole.RESPONDER);
        activeUser(admin, OrgRole.VIEWER);
        JsonNode seats = json(call(HttpMethod.GET, "/api/v1/seats", sessionOf(admin), null).andExpect(status().isOk()));
        assertThat(seats.path("plan").asString()).isEqualTo("FREE");
        assertThat(seats.path("used").asInt()).isEqualTo(2);
        assertThat(seats.path("limit").asInt()).isEqualTo(5);
        assertThat(seats.path("byRole").path("ADMIN").asInt()).isEqualTo(1);
        assertThat(seats.path("byRole").path("VIEWER").asInt()).isEqualTo(1);
        assertThat(seats.path("seats")).hasSize(3);
        call(HttpMethod.GET, "/api/v1/seats", sessionOf(activeUser(admin, OrgRole.RESPONDER)), null).andExpect(status().isForbidden());
    }

    @Test
    void aDeactivatedUsersSessionStopsWorkingAtOnce() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        String token = sessionOf(u);
        call(HttpMethod.GET, "/api/v1/org", token, null).andExpect(status().isOk());
        users.deactivate(admin.orgId(), new Actor.UserActor(admin.id()), new UserId(u.id().value()));
        call(HttpMethod.GET, "/api/v1/org", token, null).andExpect(status().isUnauthorized());
    }
}
