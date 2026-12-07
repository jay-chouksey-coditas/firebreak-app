package com.firebreak.admin.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class ApiKeyApiIT extends ApiIT {

    private String createKey(String adminToken, OrgRole role) throws Exception {
        JsonNode created = json(call(HttpMethod.POST, "/api/v1/api-keys", adminToken,
                "{\"name\":\"CI\",\"role\":\"" + role + "\"}").andExpect(status().isCreated()));
        return created.path("secret").asString();
    }

    @Test
    void createReturnsTheSecretOnceAndListsNeverDo() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);

        JsonNode created = json(call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"CI\",\"role\":\"RESPONDER\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.secret").value(org.hamcrest.Matchers.startsWith("fbk_"))));
        String secret = created.path("secret").asString();

        String list = call(HttpMethod.GET, "/api/v1/api-keys", token, null).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].prefix").value(created.path("key").path("prefix").asString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain(secret).doesNotContain("secret");
    }

    @Test
    void aKeyAuthenticatesRequestsAndActsAsAnIntegration() throws Exception {
        UserRecord admin = signUpAdmin();
        String adminToken = sessionOf(admin);
        String key = createKey(adminToken, OrgRole.ADMIN);

        call(HttpMethod.GET, "/api/v1/org", key, null).andExpect(status().isOk());
        // an Admin-role key may call admin endpoints; the audit entry names the key, not a person
        String email = uniqueEmail("by-key");
        call(HttpMethod.POST, "/api/v1/users", key, "{\"name\":\"Via key\",\"email\":\"" + email + "\",\"orgRole\":\"VIEWER\"}")
                .andExpect(status().isCreated());
        JsonNode audit = json(call(HttpMethod.GET, "/api/v1/audit-events?entityType=User&action=CREATED", adminToken, null)
                .andExpect(status().isOk()));
        boolean byKey = false;
        for (JsonNode item : audit.path("items")) {
            if ("INTEGRATION".equals(item.path("actor").path("type").asString())
                    && item.path("actor").path("id").asString().startsWith("api-key:")) {
                byKey = true;
            }
        }
        assertThat(byKey).isTrue();
    }

    @Test
    void aViewerKeyIsRefusedOnAdminEndpointsAndCannotEditAProfile() throws Exception {
        UserRecord admin = signUpAdmin();
        String key = createKey(sessionOf(admin), OrgRole.VIEWER);
        call(HttpMethod.GET, "/api/v1/org", key, null).andExpect(status().isOk());
        call(HttpMethod.POST, "/api/v1/users", key, "{\"name\":\"x\",\"email\":\"x@acme.io\",\"orgRole\":\"VIEWER\"}")
                .andExpect(status().isForbidden());
        call(HttpMethod.GET, "/api/v1/api-keys", key, null).andExpect(status().isForbidden());
        call(HttpMethod.PATCH, "/api/v1/me", key, "{\"name\":\"x\"}").andExpect(status().isForbidden());
        call(HttpMethod.GET, "/api/v1/me", key, null).andExpect(status().isOk()).andExpect(jsonPath("$.user").doesNotExist())
                .andExpect(jsonPath("$.orgRole").value("VIEWER"));
    }

    @Test
    void aRevokedKeyIs401AndRevokingTwiceIsFine() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        JsonNode created = json(call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"CI\",\"role\":\"VIEWER\"}"));
        String key = created.path("secret").asString();
        String id = created.path("key").path("id").asString();
        call(HttpMethod.GET, "/api/v1/org", key, null).andExpect(status().isOk());

        call(HttpMethod.DELETE, "/api/v1/api-keys/" + id, token, null).andExpect(status().isNoContent());
        call(HttpMethod.DELETE, "/api/v1/api-keys/" + id, token, null).andExpect(status().isNoContent());
        call(HttpMethod.GET, "/api/v1/org", key, null).andExpect(status().isUnauthorized());
    }

    @Test
    void anUnknownOrMalformedKeyIs401() throws Exception {
        call(HttpMethod.GET, "/api/v1/org", "fbk_abcdefgh_nonsense-secret-value", null).andExpect(status().isUnauthorized());
        call(HttpMethod.GET, "/api/v1/org", "fbk_", null).andExpect(status().isUnauthorized());
    }

    @Test
    void nonAdminsCannotManageKeys() throws Exception {
        UserRecord admin = signUpAdmin();
        for (OrgRole role : new OrgRole[] {OrgRole.RESPONDER, OrgRole.VIEWER}) {
            String token = sessionOf(activeUser(admin, role));
            call(HttpMethod.GET, "/api/v1/api-keys", token, null).andExpect(status().isForbidden());
            call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"x\",\"role\":\"ADMIN\"}").andExpect(status().isForbidden());
            call(HttpMethod.DELETE, "/api/v1/api-keys/" + java.util.UUID.randomUUID(), token, null).andExpect(status().isForbidden());
        }
    }

    @Test
    void invalidPayloadsAreRejectedAndForeignKeysAre404() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        String token = sessionOf(admin);
        call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"role\":\"ADMIN\"}").andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"x\"}").andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"x\",\"role\":\"BOSS\"}").andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"x\",\"role\":\"ADMIN\",\"expiresAt\":\"2020-01-01T00:00:00Z\"}")
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"x\",\"role\":\"ADMIN\",\"expiresAt\":\"tomorrow\"}")
                .andExpect(status().isBadRequest());
        call(HttpMethod.POST, "/api/v1/api-keys", token, "{\"name\":\"x\",\"role\":\"ADMIN\",\"extra\":1}").andExpect(status().isBadRequest());

        String foreign = json(call(HttpMethod.POST, "/api/v1/api-keys", sessionOf(other), "{\"name\":\"x\",\"role\":\"ADMIN\"}"))
                .path("key").path("id").asString();
        call(HttpMethod.DELETE, "/api/v1/api-keys/" + foreign, token, null).andExpect(status().isNotFound());
    }

    @Test
    void creatingKeysDoesNotChangeSeatsUsed() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        int before = users.seats(admin.orgId()).used();
        createKey(token, OrgRole.ADMIN);
        createKey(token, OrgRole.RESPONDER);
        assertThat(users.seats(admin.orgId()).used()).isEqualTo(before);
    }
}
