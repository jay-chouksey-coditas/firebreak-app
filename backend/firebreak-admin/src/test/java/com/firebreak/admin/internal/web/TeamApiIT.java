package com.firebreak.admin.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class TeamApiIT extends ApiIT {

    private String createTeam(String token, String name) throws Exception {
        return json(call(HttpMethod.POST, "/api/v1/teams", token, "{\"name\":\"" + name + "\"}").andExpect(status().isCreated()))
                .path("id").asString();
    }

    @Test
    void createListAndGet() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        String id = createTeam(token, "Platform");
        call(HttpMethod.GET, "/api/v1/teams/" + id, sessionOf(activeUser(admin, OrgRole.VIEWER)), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Platform")).andExpect(jsonPath("$.archived").value(false));
        assertThat(json(call(HttpMethod.GET, "/api/v1/teams", token, null)).toString()).contains(id);
    }

    @Test
    void namesAreUniqueIgnoringCaseAndValidated() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        createTeam(token, "Platform");
        call(HttpMethod.POST, "/api/v1/teams", token, "{\"name\":\"PLATFORM\"}").andExpect(status().isConflict());
        call(HttpMethod.POST, "/api/v1/teams", token, "{\"name\":\"  \"}").andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/teams", token, "{\"name\":\"x\",\"onCallScheduleRef\":{\"provider\":\"NOPE\",\"externalScheduleId\":\"s\"}}")
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/teams", token, "{\"name\":\"x\",\"archived\":true}").andExpect(status().isBadRequest());
    }

    @Test
    void scheduleRefLeadsContactsAndMembers() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord member = activeUser(admin, OrgRole.RESPONDER);
        String token = sessionOf(admin);
        String id = createTeam(token, "Data");
        String path = "/api/v1/teams/" + id;

        call(HttpMethod.PATCH, path, token, "{\"onCallScheduleRef\":{\"provider\":\"PAGERDUTY\",\"externalScheduleId\":\"P123\"}}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.onCallScheduleRef.provider").value("PAGERDUTY"));
        call(HttpMethod.PATCH, path, token, "{\"leadIds\":[\"" + member.id().value() + "\"]}").andExpect(status().isBadRequest()); // not a member yet
        call(HttpMethod.PUT, path + "/members", token, "{\"memberIds\":[\"" + member.id().value() + "\"]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.memberIds[0]").value(member.id().value().toString()));
        call(HttpMethod.PATCH, path, token, "{\"leadIds\":[\"" + member.id().value() + "\"],\"escalationContactIds\":[\"" + member.id().value() + "\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.leadIds[0]").value(member.id().value().toString()));
        call(HttpMethod.PATCH, path, token, "{\"onCallScheduleRef\":null}").andExpect(status().isOk())
                .andExpect(jsonPath("$.onCallScheduleRef").doesNotExist());
        call(HttpMethod.PUT, path + "/members", token, "{\"memberIds\":[\"" + UUID.randomUUID() + "\"]}").andExpect(status().isBadRequest());
        call(HttpMethod.PUT, path + "/members", token, "{}").andExpect(status().isBadRequest());
    }

    @Test
    void archivingMakesATeamReadOnlyAndIsRepeatable() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        String id = createTeam(token, "Old");
        call(HttpMethod.POST, "/api/v1/teams/" + id + "/archive", token, null).andExpect(status().isOk()).andExpect(jsonPath("$.archived").value(true));
        call(HttpMethod.POST, "/api/v1/teams/" + id + "/archive", token, null).andExpect(status().isOk());
        call(HttpMethod.PATCH, "/api/v1/teams/" + id, token, "{\"name\":\"Renamed\"}").andExpect(status().isConflict());
        assertThat(json(call(HttpMethod.GET, "/api/v1/teams", token, null)).toString()).doesNotContain(id);
        assertThat(json(call(HttpMethod.GET, "/api/v1/teams?includeArchived=true", token, null)).toString()).contains(id);
        createTeam(token, "Old"); // the name is free again
    }

    @Test
    void membersReadButOnlyAdminsWriteAndOtherOrganisationsAre404() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        String id = createTeam(sessionOf(admin), "Mine");
        String responder = sessionOf(activeUser(admin, OrgRole.RESPONDER));
        call(HttpMethod.GET, "/api/v1/teams", responder, null).andExpect(status().isOk());
        call(HttpMethod.POST, "/api/v1/teams", responder, "{\"name\":\"Nope\"}").andExpect(status().isForbidden());
        call(HttpMethod.POST, "/api/v1/teams/" + id + "/archive", responder, null).andExpect(status().isForbidden());

        String foreign = sessionOf(other);
        call(HttpMethod.GET, "/api/v1/teams/" + id, foreign, null).andExpect(status().isNotFound());
        call(HttpMethod.POST, "/api/v1/teams/" + id + "/archive", foreign, null).andExpect(status().isNotFound());
        call(HttpMethod.PUT, "/api/v1/teams/" + id + "/members", foreign, "{\"memberIds\":[]}").andExpect(status().isNotFound());
    }

    @Test
    void thereIsNoDeleteEndpoint() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        String id = createTeam(token, "Keep");
        JsonNode r = json(call(HttpMethod.GET, "/api/v1/teams/" + id, token, null));
        assertThat(r.path("id").asString()).isEqualTo(id);
        assertThat(call(HttpMethod.DELETE, "/api/v1/teams/" + id, token, null).andReturn().getResponse().getStatus()).isIn(404, 405);
    }
}
