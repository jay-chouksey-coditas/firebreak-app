package com.firebreak.people.internal.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.firebreak.people.api.events.ParticipantJoined;
import com.firebreak.people.api.events.ParticipantLeft;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** TC-PPL-PART-001..004, 009, 020, 022, 023; ACC-002, ACC-021. */
class ParticipantsControllerTest {

    private final WebHarness h = new WebHarness();
    private final String base = "/api/v1/incidents/" + h.f.w.inc1.value() + "/participants";

    private ResultActions call(MockHttpServletRequestBuilder b) throws Exception {
        return h.mvc.perform(b);
    }

    @Test
    void joinIs201WithASessionAndIsIdempotent() throws Exception {
        h.f.w.as(h.f.w.bob);
        call(post(base + "/me")).andExpect(status().isCreated()).andExpect(jsonPath("$.userId").value(h.f.w.bob.value().toString()))
                .andExpect(jsonPath("$.joinSource").value("SELF")).andExpect(jsonPath("$.sessions.length()").value(1));
        call(post(base + "/me")).andExpect(status().isCreated()).andExpect(jsonPath("$.sessions.length()").value(1));
        assertThat(h.f.events.of(ParticipantJoined.class)).hasSize(1);
    }

    @Test
    void leaveClosesTheSessionAndRecordsActiveTime() throws Exception {
        h.f.w.as(h.f.w.bob);
        call(post(base + "/me")).andExpect(status().isCreated());
        h.f.clock.advance(Duration.ofMinutes(42));
        call(delete(base + "/me")).andExpect(status().isNoContent());
        call(delete(base + "/me")).andExpect(status().isNoContent());
        assertThat(h.f.events.of(ParticipantLeft.class)).hasSize(1);
        assertThat(h.f.events.of(ParticipantLeft.class).get(0).activeDuration()).isEqualTo(Duration.ofMinutes(42));
        call(get(base)).andExpect(jsonPath("$[0].sessions[0].leftAt").exists());
    }

    @Test
    void aViewerMayJoinWithoutEditRights() throws Exception {
        h.f.w.as(h.f.w.vera);
        call(post(base + "/me")).andExpect(status().isCreated());
    }

    @Test
    void joiningAnEndedIncidentIs409() throws Exception {
        h.f.w.as(h.f.w.bob);
        call(post("/api/v1/incidents/" + h.f.w.incRes.value() + "/participants/me")).andExpect(status().isConflict());
    }

    @Test
    void membersOfARestrictedIncidentSeeTheListOthersGet404() throws Exception {
        String restricted = "/api/v1/incidents/" + h.f.w.incR.value() + "/participants";
        h.f.w.as(h.f.w.bob);
        call(get(restricted)).andExpect(status().isOk());
        h.f.w.as(h.f.w.dan);
        call(get(restricted)).andExpect(status().isNotFound());
        call(post(restricted + "/me")).andExpect(status().isNotFound());
        call(delete(restricted + "/me")).andExpect(status().isNotFound());
    }

    @Test
    void leavingAnUnknownIncidentIs404() throws Exception {
        call(delete("/api/v1/incidents/" + java.util.UUID.randomUUID() + "/participants/me")).andExpect(status().isNotFound());
    }

    @Test
    void joinWithoutAPersonIs401() throws Exception {
        h.f.w.asSystem();
        call(post(base + "/me")).andExpect(status().isUnauthorized());
        h.anonymous();
        call(post(base + "/me")).andExpect(status().isUnauthorized());
    }
}
