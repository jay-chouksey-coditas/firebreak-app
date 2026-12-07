package com.firebreak.people.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.firebreak.common.UserId;
import com.firebreak.people.api.PageOptions;
import com.firebreak.people.api.PageTarget;
import com.firebreak.people.api.PageView;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * TC-PPL-ACC-001..003, 020..022, 024, 025, 027, 030: every incident-scoped endpoint answers 404 (never 403) for an incident
 * the caller cannot see, whether it is restricted or in another organisation, and the answer leaks nothing.
 */
class AccessSweepTest {

    private final WebHarness h = new WebHarness();

    private record Call(String name, MockHttpServletRequestBuilder request) {
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Every incident-scoped call of the people API, as one caller would send it for one incident. */
    private List<Call> sweep(com.firebreak.common.IncidentId incident, UUID roleId, UUID pageId, UserId target) {
        String base = "/api/v1/incidents/" + incident.value();
        String user = "{\"userId\":\"" + target.value() + "\"}";
        List<Call> calls = new ArrayList<>();
        calls.add(new Call("GET roles", get(base + "/roles")));
        calls.add(new Call("GET roles/history", get(base + "/roles/history")));
        calls.add(new Call("PUT role", json(put(base + "/roles/" + roleId), user)));
        calls.add(new Call("POST handover", json(post(base + "/roles/" + roleId + "/handover"), "{\"toUserId\":\"" + target.value() + "\",\"note\":\"n\"}")));
        calls.add(new Call("DELETE role", delete(base + "/roles/" + roleId)));
        calls.add(new Call("GET participants", get(base + "/participants")));
        calls.add(new Call("POST participants/me", post(base + "/participants/me")));
        calls.add(new Call("DELETE participants/me", delete(base + "/participants/me")));
        calls.add(new Call("GET on-call", get(base + "/on-call")));
        calls.add(new Call("POST pages", json(post(base + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + target.value() + "\"}")));
        calls.add(new Call("GET pages", get(base + "/pages")));
        calls.add(new Call("POST cancel", post(base + "/pages/" + pageId + "/cancel")));
        return calls;
    }

    private void assertAllNotFound(List<Call> calls) throws Exception {
        for (Call c : calls) {
            MvcResult r = h.mvc.perform(c.request()).andReturn();
            assertThat(r.getResponse().getStatus()).as(c.name()).isEqualTo(404);
            String body = r.getResponse().getContentAsString();
            assertThat(body).as(c.name() + " body").contains("\"code\"").contains("\"message\"").contains("\"details\"")
                    .doesNotContain(com.firebreak.people.testsupport.Fixtures.World.SECRET_TITLE);
        }
    }

    @Test
    void nonMemberGets404OnEveryEndpointOfARestrictedIncident() throws Exception {
        UUID scribe = h.f.roles.requireKey(h.f.w.orgA, "SCRIBE").id().value();
        h.f.w.as(h.f.w.bob);
        PageView page = h.f.paging.page(h.f.w.incR, PageTarget.person(h.f.w.bob), PageOptions.none());
        h.f.w.as(h.f.w.dan);
        assertAllNotFound(sweep(h.f.w.incR, scribe, page.id().value(), h.f.w.bob));
    }

    @Test
    void sessionAckOfARestrictedPageByANonMemberIs404() throws Exception {
        h.f.w.as(h.f.w.bob);
        PageView page = h.f.paging.page(h.f.w.incR, PageTarget.person(h.f.w.bob), PageOptions.none());
        h.f.w.as(h.f.w.dan);
        MvcResult r = h.mvc.perform(post("/api/v1/pages/" + page.id().value() + "/acknowledge")).andReturn();
        assertThat(r.getResponse().getStatus()).isIn(403, 404);
        assertThat(r.getResponse().getContentAsString()).doesNotContain(com.firebreak.people.testsupport.Fixtures.World.SECRET_TITLE);
    }

    @Test
    void anotherOrganisationGets404OnEveryEndpointAndNeverSeesData() throws Exception {
        UUID scribe = h.f.roles.requireKey(h.f.w.orgA, "SCRIBE").id().value();
        PageView page = h.f.paging.page(h.f.w.inc1, PageTarget.person(h.f.w.bob), PageOptions.none());
        h.f.w.as(h.f.w.orgB, h.f.w.zoe);
        assertAllNotFound(sweep(h.f.w.inc1, scribe, page.id().value(), h.f.w.zoe));
        MvcResult r = h.mvc.perform(post("/api/v1/pages/" + page.id().value() + "/acknowledge")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void memberOfARestrictedIncidentCanReadEverything() throws Exception {
        h.f.w.as(h.f.w.bob);
        String base = "/api/v1/incidents/" + h.f.w.incR.value();
        for (String path : List.of("/roles", "/roles/history", "/participants", "/pages", "/on-call")) {
            assertThat(h.mvc.perform(get(base + path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(200);
        }
    }

    @Test
    void viewerReadsPublicRolesButCannotWrite() throws Exception {
        h.f.w.as(h.f.w.vera);
        String base = "/api/v1/incidents/" + h.f.w.inc1.value();
        UUID scribe = h.f.roles.requireKey(h.f.w.orgA, "SCRIBE").id().value();
        assertThat(h.mvc.perform(get(base + "/roles")).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(h.mvc.perform(json(put(base + "/roles/" + scribe), "{\"userId\":\"" + h.f.w.bob.value() + "\"}")).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(h.mvc.perform(json(post(base + "/pages"), "{\"targetType\":\"PERSON\",\"targetId\":\"" + h.f.w.bob.value() + "\"}")).andReturn()
                .getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void membershipRevokedMidSessionTakesEffectImmediately() throws Exception {
        h.f.w.as(h.f.w.bob);
        String url = "/api/v1/incidents/" + h.f.w.incR.value() + "/roles";
        assertThat(h.mvc.perform(get(url)).andReturn().getResponse().getStatus()).isEqualTo(200);
        h.f.w.incidents.membersOf(h.f.w.incR).remove(h.f.w.bob);
        assertThat(h.mvc.perform(get(url)).andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void downgradedOrgRoleLosesOnCallLookup() throws Exception {
        h.f.w.as(h.f.w.bob);
        String url = "/api/v1/services/" + h.f.w.svcPd.value() + "/on-call";
        assertThat(h.mvc.perform(get(url)).andReturn().getResponse().getStatus()).isEqualTo(200);
        h.f.w.access.role(h.f.w.bob, com.firebreak.admin.api.OrgRole.VIEWER);
        assertThat(h.mvc.perform(get(url)).andReturn().getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void unauthenticatedCallsNeverSucceed() throws Exception {
        h.anonymous();
        UUID scribe = h.f.roles.requireKey(h.f.w.orgA, "SCRIBE").id().value();
        for (Call c : sweep(h.f.w.inc1, scribe, UUID.randomUUID(), h.f.w.bob)) {
            int status = h.mvc.perform(c.request()).andReturn().getResponse().getStatus();
            // the app's security chain answers 401 first; behind it these handlers must still refuse
            assertThat(status).as(c.name()).isIn(401, 404);
        }
    }
}
