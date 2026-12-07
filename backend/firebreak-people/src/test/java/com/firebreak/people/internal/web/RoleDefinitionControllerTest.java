package com.firebreak.people.internal.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.common.Actor;
import com.firebreak.people.api.NewRoleDefinition;
import com.firebreak.people.api.RoleDefinition;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-PPL-ROLEDEF-001..009, 020..028, 030..035 through REST (specs 7). */
class RoleDefinitionControllerTest {

    private final WebHarness h = new WebHarness();

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private RoleDefinition custom() {
        return h.f.roles.create(h.f.w.orgA, new NewRoleDefinition("Liaison", null, null));
    }

    @Test
    void listSeedsTheFourBuiltInsInOrder() throws Exception {
        call(get("/api/v1/incident-roles")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].key").value("IC")).andExpect(jsonPath("$[0].builtIn").value(true));
    }

    @Test
    void viewerAndResponderMayList() throws Exception {
        h.f.w.as(h.f.w.vera);
        call(get("/api/v1/incident-roles")).andExpect(status().isOk());
        h.f.w.as(h.f.w.bob);
        call(get("/api/v1/incident-roles")).andExpect(status().isOk());
    }

    @Test
    void adminCreatesACustomRoleWithADerivedKey() throws Exception {
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"Customer Liaison\",\"description\":\"Talks to customers\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.key").value("customer-liaison"))
                .andExpect(jsonPath("$.builtIn").value(false)).andExpect(jsonPath("$.archived").value(false));
        call(get("/api/v1/incident-roles")).andExpect(jsonPath("$.length()").value(5));
    }

    @Test
    void duplicateKeyIs409() throws Exception {
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"Liaison\"}")).andExpect(status().isCreated());
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"liaison\"}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").exists());
    }

    @Test
    void invalidNamesAre422WithDetails() throws Exception {
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"  \"}")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.details[0]").value(org.hamcrest.Matchers.containsString("name")));
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"" + "x".repeat(121) + "\"}")).andExpect(status().isUnprocessableEntity());
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"ok\",\"description\":\"" + "d".repeat(2001) + "\"}"))
                .andExpect(status().isUnprocessableEntity());
        call(get("/api/v1/incident-roles")).andExpect(jsonPath("$.length()").value(4));
    }

    @Test
    void nonAdminCannotCreateUpdateOrArchive() throws Exception {
        RoleDefinition custom = custom();
        h.f.w.as(h.f.w.bob);
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"Nope\"}")).andExpect(status().isForbidden());
        call(json(put("/api/v1/incident-roles/" + custom.id().value()), "{\"name\":\"Renamed\"}")).andExpect(status().isForbidden());
        call(delete("/api/v1/incident-roles/" + custom.id().value())).andExpect(status().isForbidden());
    }

    @Test
    void updateRenamesButNeverChangesTheKey() throws Exception {
        RoleDefinition custom = custom();
        call(json(put("/api/v1/incident-roles/" + custom.id().value()), "{\"name\":\"Customer Voice\",\"description\":\"d\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Customer Voice")).andExpect(jsonPath("$.key").value("liaison"));
        call(json(put("/api/v1/incident-roles/" + custom.id().value()), "{\"key\":\"other\"}")).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void archiveCustomRoleIs204AndBuiltInIs409() throws Exception {
        RoleDefinition custom = custom();
        call(delete("/api/v1/incident-roles/" + custom.id().value())).andExpect(status().isNoContent());
        call(get("/api/v1/incident-roles")).andExpect(jsonPath("$.length()").value(4));
        call(get("/api/v1/incident-roles?includeArchived=true")).andExpect(jsonPath("$.length()").value(5));
        RoleDefinition ic = h.f.roles.requireKey(h.f.w.orgA, "IC");
        call(delete("/api/v1/incident-roles/" + ic.id().value())).andExpect(status().isConflict());
        call(delete("/api/v1/incident-roles/" + custom.id().value())).andExpect(status().isNoContent());
    }

    @Test
    void unknownRoleAndRoleOfAnotherOrgAre404() throws Exception {
        call(json(put("/api/v1/incident-roles/" + UUID.randomUUID()), "{\"name\":\"x\"}")).andExpect(status().isNotFound());
        RoleDefinition other = custom();
        h.f.w.ctx.org = h.f.w.orgB;
        h.f.w.ctx.actor = new Actor.UserActor(h.f.w.zoe);
        h.f.w.access.role(h.f.w.zoe, com.firebreak.admin.api.OrgRole.ADMIN);
        call(delete("/api/v1/incident-roles/" + other.id().value())).andExpect(status().isNotFound());
    }

    @Test
    void unauthenticatedRequestIs401() throws Exception {
        h.anonymous();
        call(get("/api/v1/incident-roles")).andExpect(status().isUnauthorized());
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"x\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void errorBodiesHaveCodeMessageAndDetails() throws Exception {
        call(json(post("/api/v1/incident-roles"), "{\"name\":\"\"}")).andExpect(jsonPath("$.code").exists())
                .andExpect(jsonPath("$.message").exists()).andExpect(jsonPath("$.details").isArray());
    }
}
