package com.firebreak.catalog.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.catalog.api.ServiceView;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-CAT-SVC-033/034/049, UPD-021/022/045, READ-020..026, AUTH-020/021/027..029, DEP-025..027, RUN-028, ORG-020/022, LIFE-005. */
class ServiceControllerTest {

    private final WebHarness h = new WebHarness();

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String createBody(String key, String name) {
        return "{\"key\":\"" + key + "\",\"name\":\"" + name + "\",\"owningTeamId\":\"" + h.f.teamPay.value()
                + "\",\"tier\":\"TIER_2\",\"onCallRef\":{\"tool\":\"PAGERDUTY\",\"externalServiceId\":\"PX1\"},"
                + "\"alertMatchRules\":[{\"labelKey\":\"service\",\"labelValue\":\"" + key + "\"}]}";
    }

    @Test
    void createReturns201WithLocationEtagAndBody() throws Exception {
        call(json(post("/api/v1/services"), createBody("checkout", "Checkout")))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.key").value("checkout"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.tier").value("TIER_2"))
                .andExpect(jsonPath("$.onCallRef.externalServiceId").value("PX1"))
                .andExpect(jsonPath("$.alertMatchRules[0].labelValue").value("checkout"))
                .andExpect(jsonPath("$.version").value(0));
    }

    @Test
    void createWithDependenciesAndRunbooks() throws Exception {
        ServiceView dep = h.f.create("db");
        String body = "{\"key\":\"api\",\"name\":\"Api\",\"owningTeamId\":\"" + h.f.teamPay.value() + "\",\"dependsOn\":[\""
                + dep.id().value() + "\"],\"runbooks\":[{\"title\":\"R\",\"url\":\"https://wiki.example.com/r\"}]}";
        call(json(post("/api/v1/services"), body)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.dependsOn[0]").value(dep.id().value().toString()))
                .andExpect(jsonPath("$.runbooks[0].title").value("R"));
    }

    @Test
    void invalidBodiesAre422AndDuplicateNameIs409() throws Exception {
        call(json(post("/api/v1/services"), "{\"key\":\"Bad Key\",\"name\":\"X\",\"owningTeamId\":\"" + h.f.teamPay.value() + "\"}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        call(json(post("/api/v1/services"), "{\"key\":\"a\",\"name\":\"X\",\"owningTeamId\":\"" + h.f.teamPay.value() + "\",\"tier\":\"tier_1\"}"))
                .andExpect(status().isUnprocessableEntity());
        call(json(post("/api/v1/services"), "{\"key\":\"a\",\"name\":\"X\",\"owningTeamId\":\"" + h.f.teamPay.value()
                + "\",\"onCallRef\":{\"tool\":\"NOPE\",\"externalServiceId\":\"1\"}}")).andExpect(status().isUnprocessableEntity());
        call(json(post("/api/v1/services"), createBody("one", "Same"))).andExpect(status().isCreated());
        call(json(post("/api/v1/services"), createBody("two", "SAME"))).andExpect(status().isConflict());
        call(json(post("/api/v1/services"), "not json")).andExpect(status().is4xxClientError());
    }

    @Test
    void getByIdAndKeyIncludeVersionAndOtherOrgsAre404() throws Exception {
        ServiceView v = h.f.create("a");
        call(get("/api/v1/services/" + v.id().value())).andExpect(status().isOk()).andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.id").value(v.id().value().toString())).andExpect(jsonPath("$.ownerMissing").value(false));
        call(get("/api/v1/services/by-key/a")).andExpect(status().isOk()).andExpect(jsonPath("$.key").value("a"));
        call(get("/api/v1/services/" + UUID.randomUUID())).andExpect(status().isNotFound());
        call(get("/api/v1/services/by-key/zzz")).andExpect(status().isNotFound());
        h.as(h.f.orgB, h.f.admin);
        call(get("/api/v1/services/" + v.id().value())).andExpect(status().isNotFound());
        call(get("/api/v1/services/by-key/a")).andExpect(status().isNotFound());
        call(json(put("/api/v1/services/" + v.id().value()), createBody("a", "Renamed")).header("If-Match", "0"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listFiltersPagesAndRejectsBadParameters() throws Exception {
        h.f.create("alpha");
        h.f.create("beta");
        ServiceView gone = h.f.create("gamma");
        h.f.admins.archive(h.f.orgA, h.f.admin, gone.id());
        call(get("/api/v1/services")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.size").value(50));
        call(get("/api/v1/services").param("q", "ALP")).andExpect(jsonPath("$.items[0].key").value("alpha"));
        call(get("/api/v1/services").param("status", "ARCHIVED")).andExpect(jsonPath("$.total").value(1));
        call(get("/api/v1/services").param("size", "1").param("page", "1")).andExpect(jsonPath("$.items.length()").value(1));
        call(get("/api/v1/services").param("size", "0")).andExpect(status().isUnprocessableEntity());
        call(get("/api/v1/services").param("size", "201")).andExpect(status().isUnprocessableEntity());
        call(get("/api/v1/services").param("tier", "X")).andExpect(status().isUnprocessableEntity());
        call(get("/api/v1/services").param("status", "WHAT")).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void updateNeedsIfMatchAndDetectsStaleVersions() throws Exception {
        ServiceView v = h.f.create("a");
        String path = "/api/v1/services/" + v.id().value();
        call(json(put(path), createBody("a", "New name"))).andExpect(status().isPreconditionRequired());
        call(json(put(path), createBody("a", "New name")).header("If-Match", "abc")).andExpect(status().isUnprocessableEntity());
        call(json(put(path), createBody("a", "New name")).header("If-Match", "\"0\"")).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New name")).andExpect(jsonPath("$.version").value(1))
                .andExpect(header().string("ETag", "\"1\""));
        call(json(put(path), createBody("a", "Newer")).header("If-Match", "0")).andExpect(status().isConflict());
    }

    @Test
    void archiveAndRestoreAre204AndRestoreClashIs409() throws Exception {
        ServiceView v = h.f.create(h.f.orgA, "a", "Alpha", h.f.teamPay);
        String path = "/api/v1/services/" + v.id().value();
        call(post(path + "/archive")).andExpect(status().isNoContent());
        call(get(path)).andExpect(jsonPath("$.status").value("ARCHIVED"));
        h.f.create(h.f.orgA, "b", "Alpha", h.f.teamPay);
        call(post(path + "/restore")).andExpect(status().isConflict());
    }

    @Test
    void rolesAreEnforced() throws Exception {
        ServiceView v = h.f.create("a");
        String path = "/api/v1/services/" + v.id().value();
        h.as(h.f.orgA, h.f.viewer);
        call(get(path)).andExpect(status().isOk());
        call(json(post("/api/v1/services"), createBody("n", "N"))).andExpect(status().isForbidden());
        call(json(put(path), createBody("a", "X")).header("If-Match", "0")).andExpect(status().isForbidden());
        call(post(path + "/archive")).andExpect(status().isForbidden());
        call(json(put(path + "/dependencies"), "{\"dependsOn\":[]}").header("If-Match", "0")).andExpect(status().isForbidden());
        h.as(h.f.orgA, h.f.responder);
        call(json(post("/api/v1/services"), createBody("n", "N"))).andExpect(status().isForbidden());
        call(post(path + "/restore")).andExpect(status().isForbidden());
    }

    @Test
    void noRequestContextIs401() throws Exception {
        h.ctx.org = null;
        call(get("/api/v1/services")).andExpect(status().isUnauthorized());
    }

    @Test
    void dependenciesAreSetByAdminOrOwningTeamResponder() throws Exception {
        ServiceView a = h.f.create("a");
        ServiceView b = h.f.create("b");
        String path = "/api/v1/services/" + a.id().value() + "/dependencies";
        String body = "{\"dependsOn\":[\"" + b.id().value() + "\"]}";
        call(json(put(path), body)).andExpect(status().isPreconditionRequired());
        call(json(put(path), "{}").header("If-Match", "0")).andExpect(status().isUnprocessableEntity());
        call(json(put(path), body).header("If-Match", "0")).andExpect(status().isOk())
                .andExpect(jsonPath("$.dependsOn[0]").value(b.id().value().toString())).andExpect(jsonPath("$.version").value(1));

        h.as(h.f.orgA, h.f.responder);
        call(json(put(path), "{\"dependsOn\":[]}").header("If-Match", "1")).andExpect(status().isForbidden());
        h.f.directory.addMember(h.f.orgA, h.f.teamPay, h.f.responderUser);
        call(json(put(path), "{\"dependsOn\":[]}").header("If-Match", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.dependsOn.length()").value(0));
        call(json(put(path), "{\"dependsOn\":[\"" + UUID.randomUUID() + "\"]}").header("If-Match", "2")).andExpect(status().isUnprocessableEntity());
        call(json(put(path), body).header("If-Match", "0")).andExpect(status().isConflict());
    }

    @Test
    void runbooksAreReadAndFullyReplaced() throws Exception {
        ServiceView a = h.f.create("a");
        String path = "/api/v1/services/" + a.id().value() + "/runbooks";
        call(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        String body = "{\"runbooks\":[{\"title\":\"One\",\"url\":\"https://wiki.example.com/1\"},"
                + "{\"title\":\"Two\",\"url\":\"https://wiki.example.com/2\"}]}";
        call(json(put(path), body)).andExpect(status().isPreconditionRequired());
        call(json(put(path), body).header("If-Match", "0")).andExpect(status().isOk())
                .andExpect(jsonPath("$.runbooks[1].title").value("Two"));
        call(get(path)).andExpect(jsonPath("$[0].title").value("One")).andExpect(jsonPath("$[1].position").value(1));
        call(json(put(path), "{\"runbooks\":[{\"title\":\"Bad\",\"url\":\"javascript:alert(1)\"}]}").header("If-Match", "1"))
                .andExpect(status().isUnprocessableEntity());
        call(json(put(path), "{}").header("If-Match", "1")).andExpect(status().isUnprocessableEntity());
        call(get("/api/v1/services/" + UUID.randomUUID() + "/runbooks")).andExpect(status().isNotFound());
    }

    @Test
    void alertMatchRulesListsActiveServicesOfTheOrgOnly() throws Exception {
        ServiceView a = h.f.create("a");
        h.f.admins.update(h.f.orgA, h.f.admin, a.id(), new com.firebreak.catalog.api.ServiceDraft("a", a.name(), h.f.teamPay, null, null,
                java.util.List.of(new com.firebreak.catalog.api.AlertMatchRule("service", "a"))), 0);
        ServiceView gone = h.f.create("gone");
        h.f.admins.archive(h.f.orgA, h.f.admin, gone.id());
        call(get("/api/v1/service-catalog/alert-match-rules")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.serviceId=='" + a.id().value() + "')].rules[0].labelKey").value("service"));
        h.as(h.f.orgB, h.f.admin);
        String other = call(get("/api/v1/service-catalog/alert-match-rules")).andReturn().getResponse().getContentAsString();
        assertThat(other).isEqualTo("[]");
    }

    @Test
    void unknownFieldsInBodiesAreIgnored() throws Exception {
        call(json(post("/api/v1/services"), createBody("x", "X").replaceFirst("\\{", "{\"status\":\"ARCHIVED\",\"version\":9,")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE")).andExpect(jsonPath("$.version").value(0));
    }
}
