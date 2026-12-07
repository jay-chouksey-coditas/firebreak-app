package com.firebreak.admin.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.admin.api.OrgRole;
import com.firebreak.admin.internal.user.UserRecord;
import com.firebreak.admin.support.ApiIT;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

class AuditApiIT extends ApiIT {

    private List<String> entityTypes(JsonNode page) {
        List<String> out = new ArrayList<>();
        page.path("items").forEach(i -> out.add(i.path("entityType").asString()));
        return out;
    }

    @Test
    void adminsSeeTheirChangesNewestFirstWithBeforeAndAfter() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        clock.advance(java.time.Duration.ofMinutes(1));
        call(HttpMethod.PATCH, "/api/v1/org", token, "{\"name\":\"Audited\"}").andExpect(status().isOk());

        JsonNode page = json(call(HttpMethod.GET, "/api/v1/audit-events?entityType=Organisation", token, null).andExpect(status().isOk()));
        JsonNode newest = page.path("items").get(0);
        assertThat(newest.path("action").asString()).isEqualTo("UPDATED");
        assertThat(newest.path("actor").path("type").asString()).isEqualTo("USER");
        assertThat(newest.path("actor").path("id").asString()).isEqualTo(admin.id().value().toString());
        assertThat(newest.path("before").path("name").asString()).startsWith("Org ");
        assertThat(newest.path("after").path("name").asString()).isEqualTo("Audited");
        assertThat(page.path("items").get(1).path("action").asString()).isEqualTo("CREATED");
    }

    @Test
    void filtersAndPaging() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        for (int i = 0; i < 3; i++) {
            clock.advance(java.time.Duration.ofSeconds(1));
            call(HttpMethod.PATCH, "/api/v1/org", token, "{\"name\":\"N" + i + "\"}").andExpect(status().isOk());
        }
        JsonNode all = json(call(HttpMethod.GET, "/api/v1/audit-events?size=2", token, null));
        assertThat(all.path("items")).hasSize(2);
        assertThat(all.path("nextCursor").asString()).isNotBlank();
        JsonNode next = json(call(HttpMethod.GET, "/api/v1/audit-events?size=2&cursor=" + all.path("nextCursor").asString(), token, null));
        assertThat(next.path("items").get(0).path("id").asString()).isNotEqualTo(all.path("items").get(0).path("id").asString());

        assertThat(entityTypes(json(call(HttpMethod.GET, "/api/v1/audit-events?entityType=User", token, null)))).containsOnly("User");
        assertThat(json(call(HttpMethod.GET, "/api/v1/audit-events?action=DELETED", token, null)).path("items")).isEmpty();
        Instant future = clock.instant().plusSeconds(3600);
        assertThat(json(call(HttpMethod.GET, "/api/v1/audit-events?from=" + future, token, null)).path("items")).isEmpty();
    }

    @Test
    void badFiltersAre400() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        call(HttpMethod.GET, "/api/v1/audit-events?action=EXPLODED", token, null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/api/v1/audit-events?from=yesterday", token, null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/api/v1/audit-events?from=2026-12-02T00:00:00Z&to=2026-12-01T00:00:00Z", token, null).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/api/v1/audit-events?cursor=garbage", token, null).andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminsReadItAndEachOrganisationSeesOnlyItsOwn() throws Exception {
        UserRecord admin = signUpAdmin();
        UserRecord other = signUpAdmin();
        for (OrgRole role : new OrgRole[] {OrgRole.RESPONDER, OrgRole.VIEWER}) {
            call(HttpMethod.GET, "/api/v1/audit-events", sessionOf(activeUser(admin, role)), null).andExpect(status().isForbidden());
        }
        JsonNode mine = json(call(HttpMethod.GET, "/api/v1/audit-events?size=200", sessionOf(admin), null));
        JsonNode theirs = json(call(HttpMethod.GET, "/api/v1/audit-events?size=200", sessionOf(other), null));
        assertThat(mine.toString()).doesNotContain(other.id().value().toString());
        assertThat(theirs.toString()).doesNotContain(admin.id().value().toString());
    }

    @Test
    void personalFieldsAreShownFromTheVaultNotStoredInTheClear() throws Exception {
        UserRecord admin = signUpAdmin();
        String token = sessionOf(admin);
        UserRecord u = activeUser(admin, OrgRole.VIEWER);
        clock.advance(java.time.Duration.ofMinutes(1)); // order newest-first deterministically
        call(HttpMethod.PATCH, "/api/v1/users/" + u.id().value(), token, "{\"name\":\"Secret Name\"}").andExpect(status().isOk());

        String stored = jdbc.sql("select after_json from audit_entry where org_id = ? and entity_id = ? order by seq desc limit 1")
                .params(admin.orgId().value(), u.id().value().toString()).query(String.class).single();
        assertThat(stored).doesNotContain("Secret Name");
        JsonNode page = json(call(HttpMethod.GET, "/api/v1/audit-events?entityType=User&entityId=" + u.id().value(), token, null));
        assertThat(page.path("items").get(0).path("after").path("name").asString()).isEqualTo("Secret Name");
    }
}
