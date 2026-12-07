package com.firebreak.people.internal.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.people.api.OnCallResponder;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-PPL-ONCALL-001, 004, 020..024; ACC-002, ACC-022. */
class OnCallControllerTest {

    private final WebHarness h = new WebHarness();

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    private static OnCallResponder named(String name, String email) {
        return new OnCallResponder(null, name, email, 1, null);
    }

    @Test
    void serviceAnswerNamesTheToolResponderAndMatchedUser() throws Exception {
        h.f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        h.f.w.as(h.f.w.bob);
        call(get("/api/v1/services/" + h.f.w.svcPd.value() + "/on-call")).andExpect(status().isOk()).andExpect(jsonPath("$.source").value("PAGERDUTY"))
                .andExpect(jsonPath("$.stale").value(false)).andExpect(jsonPath("$.responders[0].userId").value(h.f.w.bob.value().toString()))
                .andExpect(jsonPath("$.responders[0].name").value("Bob"));
    }

    @Test
    void teamAnswerUsesTheTeamReference() throws Exception {
        h.f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        call(get("/api/v1/teams/" + h.f.w.teamPd.value() + "/on-call")).andExpect(status().isOk()).andExpect(jsonPath("$.responders.length()").value(1));
    }

    @Test
    void toolFailureIsNeverAnErrorButAWarning() throws Exception {
        h.f.pagerduty.failure = new IllegalStateException("boom");
        call(get("/api/v1/services/" + h.f.w.svcPd.value() + "/on-call")).andExpect(status().isOk()).andExpect(jsonPath("$.source").value(org.hamcrest.Matchers.not("PAGERDUTY")));
    }

    @Test
    void unknownServiceOrTeamIs404() throws Exception {
        call(get("/api/v1/services/" + UUID.randomUUID() + "/on-call")).andExpect(status().isNotFound());
        call(get("/api/v1/teams/" + UUID.randomUUID() + "/on-call")).andExpect(status().isNotFound());
    }

    @Test
    void aViewerMayNotLookUpServiceOrTeamOnCall() throws Exception {
        h.f.w.as(h.f.w.vera);
        call(get("/api/v1/services/" + h.f.w.svcPd.value() + "/on-call")).andExpect(status().isForbidden());
        call(get("/api/v1/teams/" + h.f.w.teamPd.value() + "/on-call")).andExpect(status().isForbidden());
    }

    @Test
    void incidentAnswerHasOneEntryPerAffectedService() throws Exception {
        h.f.pagerduty.responders = List.of(named("Bob", "bob@example.test"));
        h.f.opsgenie.responders = List.of(named("Carol", "carol@example.test"));
        call(get("/api/v1/incidents/" + h.f.w.inc1.value() + "/on-call")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void restrictedIncidentOnCallIs404ForNonMembersAnd200ForMembers() throws Exception {
        String url = "/api/v1/incidents/" + h.f.w.incR.value() + "/on-call";
        h.f.w.as(h.f.w.bob);
        call(get(url)).andExpect(status().isOk());
        h.f.w.as(h.f.w.dan);
        call(get(url)).andExpect(status().isNotFound());
    }
}
